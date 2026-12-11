package com.example.capstone.event.feedback.service;

import com.example.capstone.event.ai.service.EventAiClient;
import com.example.capstone.event.ai.service.PythonAiRunner;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.Path;

@Component
@RequiredArgsConstructor
public class PythonFeedbackExtractor implements FeedbackExtractor {
    private final PythonAiRunner runner;
    private final EventAiClient speech;
    private final ObjectMapper mapper;

    @Override
    public Result extractText(Long eventId, String text) {
        var input = mapper.createObjectNode().put("text", text).put("inputType", "TEXT");
        JsonNode result = runner.run(eventId, "FEEDBACK", input, null);
        try {
            if (!text.equals(result.path("transcript").asString()) || !"TEXT".equals(result.path("inputType").asString()))
                throw new IllegalArgumentException("Feedback transcript mismatch");
            return new Result(text, nullableText(result, "actualResponse"), EventOutcome.valueOf(result.path("outcome").asString()),
                    nullableText(result, "responseEvidence"), nullableText(result, "outcomeEvidence"),
                    result.path("model").asString(), FeedbackInputType.TEXT);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 추출 결과가 유효하지 않습니다.");
        }
    }

    @Override
    public Result extractAudio(Long eventId, Path audio) {
        var transcription = speech.transcribe(eventId, null, audio, 0);
        Result result = extractText(eventId, transcription.path("text").asString());
        return new Result(result.transcript(), result.actualResponse(), result.outcome(), result.responseEvidence(),
                result.outcomeEvidence(), result.model(), FeedbackInputType.AUDIO);
    }

    private String nullableText(JsonNode result, String field) {
        if (result.path(field).isNull()) return null;
        if (!result.path(field).isString()) throw new IllegalArgumentException("Invalid feedback field");
        return result.path(field).asString();
    }
}
