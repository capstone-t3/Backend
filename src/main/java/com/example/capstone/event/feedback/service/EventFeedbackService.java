package com.example.capstone.event.feedback.service;

import com.example.capstone.event.ai.entity.AiInputKind;
import com.example.capstone.event.ai.service.EventAiStore;
import com.example.capstone.event.ai.service.EventAiClient;
import com.example.capstone.event.feedback.dto.FeedbackResponse;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class EventFeedbackService {
    private final FeedbackStore feedbackStore;
    private final FeedbackExtractor feedbackExtractor;
    private final FeedbackAudioFiles audioFiles;
    private final EventAiStore aiStore;
    private final EventAiClient speech;

    public FeedbackResponse submitText(Long eventId, String text) {
        var job = aiStore.begin(eventId, AiInputKind.FEEDBACK_TEXT, text, null, null);
        return process(job, text, FeedbackInputType.TEXT);
    }

    public FeedbackResponse submitAudio(Long eventId, MultipartFile file) {
        aiStore.checkEvent(eventId);
        try (var audio = audioFiles.store(file)) {
            var job = aiStore.begin(eventId, AiInputKind.FEEDBACK_AUDIO, null, null, null);
            try {
                var transcription = speech.transcribe(eventId, null, audio.path(), 0);
                aiStore.transcribed(job.id(), transcription);
                return process(job, transcription.path("text").asString(), FeedbackInputType.AUDIO);
            } catch (RuntimeException exception) {
                fail(job.id(), exception);
                throw exception;
            }
        }
    }

    private FeedbackResponse process(EventAiStore.Job job, String text, FeedbackInputType type) {
        try {
            if (text.isBlank() || text.length() > 5000)
                throw new ResponseStatusException(HttpStatus.valueOf(422), "피드백에서 유효한 발화를 확인하지 못했습니다.");
            var result = feedbackExtractor.extractText(job.eventId(), text);
            if (!text.equals(result.transcript()))
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 원문과 추출 결과가 일치하지 않습니다.");
            var normalized = new FeedbackExtractor.Result(result.transcript(), result.actualResponse(), result.outcome(),
                    result.responseEvidence(), result.outcomeEvidence(), result.model(), type);
            return feedbackStore.save(job.eventId(), normalized, job.id());
        } catch (RuntimeException exception) {
            fail(job.id(), exception);
            throw exception;
        }
    }

    private void fail(Long id, RuntimeException exception) {
        aiStore.fail(id, exception instanceof ResponseStatusException status ? "HTTP_" + status.getStatusCode().value() : "PROCESSING_FAILED");
    }
}
