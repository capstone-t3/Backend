package com.example.capstone.event.guidance.service;

import com.example.capstone.event.ai.service.PythonAiRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.net.ConnectException;

@Component
public class PythonGuidanceGenerator implements GuidanceGenerator {
    private final PythonAiRunner runner;
    private final WarmGuidanceClient warm;
    private final boolean enabled;
    private final String model;
    public PythonGuidanceGenerator(@Value("${app.ai.enabled:true}") boolean enabled,
            @Value("${app.rag.python-executable:python}") String python,
            @Value("${app.rag.script:rag-service/guidance_pipeline.py}") String script,
            @Value("${app.rag.model:gpt-4.1-mini}") String model,
            @Value("${app.rag.timeout-seconds:600}") long timeout, ObjectMapper mapper, WarmGuidanceClient warm) {
        runner = new PythonAiRunner(enabled, python, script, model, timeout, mapper);
        this.warm = warm;
        this.enabled = enabled;
        this.model = model;
    }
    @Override public JsonNode generate(Long eventId, JsonNode input) {
        if (enabled) {
            try {
                var result = warm.generate(eventId, model, input);
                if (result != null) return result;
            } catch (ConnectException unavailable) {
                // No HTTP request reached the worker.
            }
        }
        return runner.run(eventId, "GUIDANCE", input, null);
    }
}
