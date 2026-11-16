package com.example.capstone.event.ai.service;

import com.example.capstone.event.ai.entity.AiInputKind;
import com.example.capstone.event.feedback.service.FeedbackAudioFiles;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;

@Service @RequiredArgsConstructor
public class SituationService {
    private final EventAiStore store;
    private final EventAiClient client;
    private final FeedbackAudioFiles temporaryAudio;
    private final IncidentAudioStorage incidentAudio;
    private final EnvironmentalAudioAnalyzer environment;

    public com.example.capstone.event.dto.response.EventDetailResponse getEvent(Long id) { return store.getEvent(id); }

    public void storeIncidentRecording(Long eventId, MultipartFile file,
            com.example.capstone.event.ai.dto.IncidentRecordingRequest metadata) {
        store.checkRecordingMetadata(eventId, metadata);
        try (var staged = temporaryAudio.store(file)) {
            String hash = EnvironmentalAudioValidation.sha256(staged.path());
            String filename = incidentAudio.save(staged.path());
            try {
                if (!store.storeRecording(eventId, metadata, filename, hash).created()) incidentAudio.delete(filename);
            } catch (RuntimeException exception) {
                incidentAudio.delete(filename);
                throw exception;
            }
        }
    }

    public boolean processQueuedRecording(Long recordId) {
        var claimed = store.claimQueuedRecording(recordId);
        if (claimed.isEmpty()) return false;
        process(claimed.get(), null);
        return true;
    }

    public void uploadIncident(Long eventId, MultipartFile file, long offset) {
        store.checkSituationAccess(eventId);
        try (var staged = temporaryAudio.store(file)) {
            String filename = incidentAudio.save(staged.path());
            EventAiStore.Job job;
            try { job = store.begin(eventId, AiInputKind.INCIDENT_AUDIO, null, filename, offset); }
            catch (RuntimeException exception) { incidentAudio.delete(filename); throw exception; }
            process(job, incidentAudio.resolve(filename));
        }
    }
    public void supplementText(Long eventId, String text) {
        process(store.begin(eventId, AiInputKind.GUARDIAN_TEXT, text, null, null), null);
    }

    public void retryIncident(Long eventId) {
        EventAiStore.Job job = store.retryIncident(eventId);
        process(job, job.incidentTranscript() == null ? incidentAudio.resolve(job.filename()) : null);
    }
    public void retryEnvironment(Long eventId) {
        process(store.retryEnvironment(eventId), null);
    }
    public void supplementAudio(Long eventId, MultipartFile file) {
        store.checkSituationAccess(eventId);
        try (var audio = temporaryAudio.store(file)) {
            process(store.begin(eventId, AiInputKind.GUARDIAN_AUDIO, null, null, null), audio.path());
        }
    }
    public void confirm(Long eventId, Long situationId, boolean matches) { store.confirm(eventId, situationId, matches); }

    private void process(EventAiStore.Job job, Path audio) {
        try {
            if (job.kind() == AiInputKind.INCIDENT_AUDIO) {
                Path original = incidentAudio.resolve(job.filename());
                if (job.environmentalAudio() == null) {
                    tools.jackson.databind.JsonNode environmental;
                    try {
                        environmental = environment.analyze(job.eventId(), job.sessionId(), original, job.offset());
                        EnvironmentalAudioValidation.validate(environmental, job.sessionId(), job.offset(), EnvironmentalAudioValidation.sha256(original));
                        if ("FAILED".equals(environmental.path("status").asString()))
                            environmental = EnvironmentalAudioValidation.failed(environmental.path("failureCode").asString());
                    } catch (RuntimeException exception) {
                        String code = AiProcessingException.codeOf(exception);
                        environmental = EnvironmentalAudioValidation.failed(code);
                    }
                    store.environmentalAudio(job.id(), environmental);
                }
                // Exactly the same stored source file is used by YAMNet and whisper-1.
                audio = job.incidentTranscript() == null ? original : null;
            }
            if (audio != null) {
                boolean incident = job.kind() == AiInputKind.INCIDENT_AUDIO;
                var transcription = client.transcribe(job.eventId(), incident ? job.sessionId() : null, audio, incident ? job.offset() : 0);
                store.transcribed(job.id(), transcription);
                if (!incident && (transcription.path("text").asString().isBlank() || transcription.path("text").asString().length() > 5000))
                    throw new ResponseStatusException(org.springframework.http.HttpStatus.valueOf(422), "유효한 보호자 설명을 확인하지 못했습니다.");
            }
            EventAiStore.Job input = store.prepareSituation(job.id());
            store.completeSituation(job.id(), client.inferSituation(job.eventId(), input.incidentTranscript(), input.guardianContext(), input.environmentalAudio()));
        } catch (RuntimeException exception) {
            String code = AiProcessingException.codeOf(exception);
            store.fail(job.id(), code);
            org.slf4j.LoggerFactory.getLogger(SituationService.class).warn(
                    "Event AI failed: eventId={}, recordId={}, code={}", job.eventId(), job.id(), code);
            throw exception;
        }
    }
}
