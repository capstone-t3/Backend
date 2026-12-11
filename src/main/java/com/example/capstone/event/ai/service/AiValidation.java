package com.example.capstone.event.ai.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

public final class AiValidation {
    private AiValidation() { }

    public static void transcription(JsonNode json, Long sessionId, long offset) {
        check(json != null && json.isObject());
        text(json, "text", 50000, true);
        check("whisper-1".equals(json.path("model").asString()) && json.path("segments").isArray());
        check(json.path("clipStartOffsetMs").isIntegralNumber() && json.path("clipStartOffsetMs").asLong() == offset);
        check(json.path("clipEndOffsetMs").isIntegralNumber() && json.path("clipEndOffsetMs").asLong() >= offset);
        check((sessionId == null ? "RECORDING_RELATIVE" : "SESSION_RELATIVE").equals(json.path("timebase").asString()));
        if (sessionId != null) check(sessionId.toString().equals(json.path("sessionId").asString()));
        String state = json.path("status").asString();
        check(state.equals(json.path("text").asString().isBlank() ? "NO_SPEECH_DETECTED" : "TRANSCRIBED"));
        for (JsonNode segment : json.path("segments")) {
            text(segment, "text", 50000, false);
            check(segment.path("startOffsetMs").isIntegralNumber() && segment.path("endOffsetMs").isIntegralNumber());
            long start = segment.path("startOffsetMs").asLong(), end = segment.path("endOffsetMs").asLong();
            check(start >= offset && end >= start && end <= json.path("clipEndOffsetMs").asLong());
            check("UNKNOWN".equals(segment.path("speaker").asString()));
        }
    }

    public static void situation(JsonNode result, JsonNode incident, String guardian) {
        situation(result, incident, guardian, null);
    }

    public static void situation(JsonNode result, JsonNode incident, String guardian, JsonNode environmental) {
        check(result != null && result.isObject());
        text(result, "title", 200, false);
        text(result, "detail", 5000, false);
        text(result, "model", 100, false);
        check(result.path("insufficientInformation").isBoolean() && result.path("evidence").isArray());
        if (result.path("insufficientInformation").asBoolean()) text(result, "insufficiencyReason", 5000, false);
        else check(result.path("insufficiencyReason").isNull() && !result.path("evidence").isEmpty());
        if ((incident == null || incident.path("text").asString().isBlank()) && (guardian == null || guardian.isBlank()))
            check(result.path("insufficientInformation").asBoolean());
        for (JsonNode evidence : result.path("evidence")) {
            text(evidence, "quote", 50000, false);
            String source = evidence.path("source").asString();
            if (source.equals("ENVIRONMENTAL_AUDIO")) {
                check(environmental != null && "ANALYZED".equals(environmental.path("status").asString()));
                check(environmental.path("candidates").valueStream().anyMatch(candidate ->
                        candidate.path("className").asString().equals(evidence.path("quote").asString())));
                continue;
            }
            String raw = source.equals("INCIDENT_TRANSCRIPT") ? incident == null ? "" : incident.path("text").asString()
                    : source.equals("GUARDIAN_DESCRIPTION") ? guardian == null ? "" : guardian : "";
            check(raw.contains(evidence.path("quote").asString()));
        }
    }

    private static void text(JsonNode json, String field, int max, boolean allowEmpty) {
        check(json.path(field).isString());
        String value = json.path(field).asString();
        check(value.length() <= max && (allowEmpty || !value.isBlank()));
    }

    private static void check(boolean valid) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "STT·LLM 결과의 형식 또는 원문 근거가 유효하지 않습니다.");
    }
}
