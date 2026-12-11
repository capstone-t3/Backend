package com.example.capstone.event.ai.service;

import com.example.capstone.event.ai.entity.AiInputKind;
import com.example.capstone.event.feedback.service.FeedbackAudioFiles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;

@Service @RequiredArgsConstructor
@Slf4j
public class SituationService {
    private final EventAiStore store;
    private final EventAiClient client;
    private final FeedbackAudioFiles temporaryAudio;
    private final IncidentAudioStorage incidentAudio;
    private final EnvironmentalAudioAnalyzer environment;
    private final IncidentHighlightSelector highlights;
    private final ApplicationEventPublisher events;
    private final ThreadPoolExecutor environmentExecutor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), (task, executor) -> {
                if (executor.isShutdown()) throw new RejectedExecutionException("Environment executor stopped");
                task.run();
            });
    @Value("${app.incident-processing.automatic-situation-enabled:false}")
    private boolean automaticSituation;
    @Value("${app.incident-processing.async-highlight-enabled:false}")
    private boolean asyncHighlight;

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
        if (automaticSituation) events.publishEvent(new SituationBackgroundWork.RecordingReady(claimed.get().eventId()));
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

    public void proposeFromRecording(Long eventId) {
        if (!automaticSituation) {
            process(store.beginFromRecording(eventId), null);
            return;
        }
        store.beginAutomaticDraft(eventId).ifPresent(job -> process(job, null));
    }

    public void refreshHighlight(Long eventId) {
        var revision = store.highlightRevision(eventId);
        store.refreshHighlight(revision, highlights.select(revision.recording(), revision.situation()));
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

    @PreDestroy
    void stopEnvironmentExecutor() {
        environmentExecutor.shutdown();
    }

    private JsonNode analyzeEnvironment(EventAiStore.Job job, Path audio) {
        long start = System.nanoTime();
        try {
            var result = environment.analyze(job.eventId(), job.sessionId(), audio, job.offset());
            EnvironmentalAudioValidation.validate(result, job.sessionId(), job.offset(), EnvironmentalAudioValidation.sha256(audio));
            return "FAILED".equals(result.path("status").asString())
                    ? EnvironmentalAudioValidation.failed(result.path("failureCode").asString()) : result;
        } catch (RuntimeException exception) {
            return EnvironmentalAudioValidation.failed(AiProcessingException.codeOf(exception));
        } finally {
            log.info("Event audio analysis. stage=YAMNET eventId={} durationMs={}", job.eventId(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
    }

    private void processIncidentAudio(EventAiStore.Job job) {
        Path original = incidentAudio.resolve(job.filename());
        var analysis = job.environmentalAudio() == null
                ? CompletableFuture.supplyAsync(() -> analyzeEnvironment(job, original), environmentExecutor) : null;
        JsonNode transcription = null;
        try {
            if (job.incidentTranscript() == null) {
                long start = System.nanoTime();
                try {
                    transcription = client.transcribe(job.eventId(), job.sessionId(), original, job.offset());
                } finally {
                    log.info("Event audio analysis. stage=STT eventId={} durationMs={}", job.eventId(),
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            }
        } finally {
            // Keep the environment result even if transcription fails, so retry can reuse it.
            if (analysis != null) store.environmentalAudio(job.id(), analysis.join());
        }
        if (transcription != null) store.transcribed(job.id(), transcription);
        store.completeHighlight(job.id(), highlights.select(store.prepareHighlight(job.id())));
    }

    private void process(EventAiStore.Job job, Path audio) {
        long start = System.nanoTime();
        try {
            if (job.kind() == AiInputKind.INCIDENT_AUDIO) {
                processIncidentAudio(job);
                return;
            }
            if (audio != null) {
                var transcription = client.transcribe(job.eventId(), null, audio, 0);
                store.transcribed(job.id(), transcription);
                if (transcription.path("text").asString().isBlank() || transcription.path("text").asString().length() > 5000)
                    throw new ResponseStatusException(org.springframework.http.HttpStatus.valueOf(422), "유효한 보호자 설명을 확인하지 못했습니다.");
            }
            EventAiStore.Job input = store.prepareSituation(job.id());
            var result = client.inferSituation(job.eventId(), input.incidentTranscript(), input.guardianContext(), input.environmentalAudio());
            AiValidation.situation(result, input.incidentTranscript(), input.guardianContext(), input.environmentalAudio());
            var incident = asyncHighlight ? null : store.highlightJob(job.eventId());
            tools.jackson.databind.JsonNode refreshed = null;
            if (incident != null) {
                try {
                    refreshed = highlights.select(incident, result);
                } catch (RuntimeException exception) {
                    log.warn(
                            "Incident highlight refresh failed: eventId={}, code={}", job.eventId(), AiProcessingException.codeOf(exception));
                }
            }
            store.completeSituation(job.id(), result, refreshed);
            events.publishEvent(new SituationBackgroundWork.DraftReady(
                    job.eventId(), job.id(), result.path("title").asString(), result.path("detail").asString(),
                    input.guardianContext(), asyncHighlight));
        } catch (RuntimeException exception) {
            String code = AiProcessingException.codeOf(exception);
            store.fail(job.id(), code);
            log.warn(
                    "Event AI failed: eventId={}, recordId={}, code={}", job.eventId(), job.id(), code);
            throw exception;
        } finally {
            log.info("Event AI processing. kind={} eventId={} durationMs={}", job.kind(), job.eventId(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
    }
}
