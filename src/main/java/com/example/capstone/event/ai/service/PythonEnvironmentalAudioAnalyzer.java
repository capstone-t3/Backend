package com.example.capstone.event.ai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.Path;

@Component
public class PythonEnvironmentalAudioAnalyzer implements EnvironmentalAudioAnalyzer {
    private final PythonAiRunner runner;
    private final ObjectMapper mapper;
    public PythonEnvironmentalAudioAnalyzer(@Value("${app.environment.enabled:true}") boolean enabled,
            @Value("${app.environment.python-executable:python}") String python,
            @Value("${app.environment.script:audio-analysis/yamnet_analysis.py}") String script,
            @Value("${app.environment.timeout-seconds:180}") long timeout, ObjectMapper mapper) {
        runner = new PythonAiRunner(enabled, python, script, "yamnet/1", timeout, mapper);
        this.mapper = mapper;
    }
    @Override public JsonNode analyze(Long eventId, Long sessionId, Path audio, long offsetMs) {
        var input = mapper.createObjectNode().put("sessionId", sessionId.toString()).put("clipStartOffsetMs", offsetMs);
        return runner.run(eventId, "ENVIRONMENT", input, audio);
    }
}
