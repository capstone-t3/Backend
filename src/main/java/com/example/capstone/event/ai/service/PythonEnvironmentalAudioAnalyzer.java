package com.example.capstone.event.ai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;

@Component
public class PythonEnvironmentalAudioAnalyzer implements EnvironmentalAudioAnalyzer {
    private final PythonAiRunner runner;
    private final ObjectMapper mapper;
    private final URI worker;
    private final Duration deadline;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    public PythonEnvironmentalAudioAnalyzer(@Value("${app.environment.enabled:true}") boolean enabled,
            @Value("${app.environment.python-executable:python}") String python,
            @Value("${app.environment.script:audio-analysis/yamnet_analysis.py}") String script,
            @Value("${app.environment.timeout-seconds:180}") long timeout,
            @Value("${app.environment.worker-url:}") String workerUrl, ObjectMapper mapper) {
        runner = new PythonAiRunner(enabled, python, script, "yamnet/1", timeout, mapper);
        this.mapper = mapper;
        var base = enabled && !workerUrl.isBlank() ? URI.create(workerUrl) : null;
        if (base != null && (!"http".equals(base.getScheme()) || !"127.0.0.1".equals(base.getHost())
                || base.getRawUserInfo() != null || base.getPort() < 1)) {
            throw new IllegalArgumentException("YAMNet worker URL must be loopback HTTP");
        }
        worker = base == null ? null : base.resolve("/analyze");
        deadline = Duration.ofSeconds(timeout);
    }
    @Override public JsonNode analyze(Long eventId, Long sessionId, Path audio, long offsetMs) {
        var input = mapper.createObjectNode().put("sessionId", sessionId.toString()).put("clipStartOffsetMs", offsetMs);
        if (worker != null) {
            var body = input.deepCopy().put("eventId", eventId.toString()).put("filename", audio.getFileName().toString());
            var request = HttpRequest.newBuilder(worker).timeout(deadline).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            try {
                var response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) throw workerFailed();
                var result = mapper.readTree(response.body());
                if (result == null || !eventId.toString().equals(result.path("eventId").asString())
                        || !"ENVIRONMENT".equals(result.path("operation").asString())) throw workerFailed();
                return result;
            } catch (ConnectException unavailable) {
                // The request did not reach the worker. Preserve the existing CLI path.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AiProcessingException(503, "AI_PROCESS_INTERRUPTED", "환경음 분석이 중단됐습니다.");
            } catch (IOException | tools.jackson.core.JacksonException failure) {
                throw workerFailed();
            }
        }
        return runner.run(eventId, "ENVIRONMENT", input, audio);
    }

    private AiProcessingException workerFailed() {
        return new AiProcessingException(502, "YAMNET_WORKER_FAILED", "환경음 분석 결과를 받지 못했습니다.");
    }
}
