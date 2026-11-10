package com.example.capstone.event.guidance.service;

import com.example.capstone.event.ai.service.PythonAiRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class PythonGuidanceGenerator implements GuidanceGenerator {
    private final PythonAiRunner runner;
    public PythonGuidanceGenerator(@Value("${app.ai.enabled:true}") boolean enabled,
            @Value("${app.rag.python-executable:python}") String python,
            @Value("${app.rag.script:rag-service/guidance_pipeline.py}") String script,
            @Value("${app.rag.model:gpt-4.1-mini}") String model,
            @Value("${app.rag.timeout-seconds:600}") long timeout, ObjectMapper mapper) {
        runner = new PythonAiRunner(enabled, python, script, model, timeout, mapper);
    }
    @Override public JsonNode generate(Long eventId, JsonNode input) { return runner.run(eventId, "GUIDANCE", input, null); }
}
