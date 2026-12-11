package com.example.capstone.event.ai.service;

import tools.jackson.databind.JsonNode;
import java.nio.file.Path;

public interface EventAiClient {
    JsonNode transcribe(Long eventId, Long sessionId, Path audio, long offsetMs);
    JsonNode inferSituation(Long eventId, JsonNode incidentTranscript, String guardianContext);
    default JsonNode inferSituation(Long eventId, JsonNode incidentTranscript, String guardianContext, JsonNode environmentalAudio) {
        return inferSituation(eventId, incidentTranscript, guardianContext);
    }
}
