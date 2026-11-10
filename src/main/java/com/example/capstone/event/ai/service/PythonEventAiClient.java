package com.example.capstone.event.ai.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.Path;

@Component
@RequiredArgsConstructor
public class PythonEventAiClient implements EventAiClient {
    private final PythonAiRunner runner;
    private final ObjectMapper mapper;

    @Override
    public JsonNode transcribe(Long eventId, Long sessionId, Path audio, long offsetMs) {
        var input = mapper.createObjectNode();
        if (sessionId != null) input.put("sessionId", sessionId.toString());
        input.put("clipStartOffsetMs", offsetMs);
        JsonNode result = runner.run(eventId, "TRANSCRIBE", input, audio);
        AiValidation.transcription(result, sessionId, offsetMs);
        return result;
    }

    @Override
    public JsonNode inferSituation(Long eventId, JsonNode incident, String guardian) {
        return inferSituation(eventId, incident, guardian, null);
    }

    @Override
    public JsonNode inferSituation(Long eventId, JsonNode incident, String guardian, JsonNode environmental) {
        var input = mapper.createObjectNode();
        input.set("incidentTranscript", incident == null ? mapper.nullNode() : incident);
        input.put("guardianContext", guardian);
        input.set("environmentalAudio", environmental == null ? mapper.nullNode() : environmental);
        JsonNode result = runner.run(eventId, "SITUATION", input, null);
        AiValidation.situation(result, incident, guardian, environmental);
        return result;
    }
}
