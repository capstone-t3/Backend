package com.example.capstone.event.guidance.service;

import com.example.capstone.event.ai.service.AiProcessingException;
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
import java.time.Duration;

@Component
public class WarmGuidanceClient {
    private final URI base;
    private final ObjectMapper mapper;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public WarmGuidanceClient(@Value("${app.rag.worker-url:}") String url,
            @Value("${app.rag.timeout-seconds:600}") long timeoutSeconds, ObjectMapper mapper) {
        base = url.isBlank() ? null : URI.create(url);
        if (base != null && (!"http".equals(base.getScheme()) || !"127.0.0.1".equals(base.getHost())
                || base.getRawUserInfo() != null || base.getPort() < 1)) {
            throw new IllegalArgumentException("Guidance worker URL must be loopback HTTP");
        }
        this.mapper = mapper;
        timeout = Duration.ofSeconds(timeoutSeconds);
    }

    JsonNode generate(Long eventId, String model, JsonNode input) throws ConnectException {
        if (base == null) return null;
        var body = mapper.createObjectNode().put("eventId", eventId).put("model", model);
        body.set("input", input);
        var result = send("/guidance", body);
        if (result == null || !result.isObject() || !eventId.toString().equals(result.path("eventId").asString())
                || !model.equals(result.path("model").asString())
                || !"GUIDANCE".equals(result.path("operation").asString())) {
            throw failed();
        }
        return result;
    }

    public boolean isEnabled() {
        return base != null;
    }

    public void prefetch(JsonNode situation) {
        if (base == null) return;
        try { send("/prefetch", situation); }
        catch (RuntimeException | ConnectException failure) {
            // A subsequent request can run retrieval normally.
            org.slf4j.LoggerFactory.getLogger(WarmGuidanceClient.class).debug("Guidance prefetch unavailable");
        }
    }

    private JsonNode send(String path, JsonNode body) throws ConnectException {
        var request = HttpRequest.newBuilder(base.resolve(path)).timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw failed();
            return mapper.readTree(response.body());
        } catch (ConnectException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AiProcessingException(503, "AI_PROCESS_INTERRUPTED", "안내 처리가 중단됐습니다.");
        } catch (IOException | tools.jackson.core.JacksonException exception) {
            throw failed();
        }
    }

    private AiProcessingException failed() {
        return new AiProcessingException(502, "GUIDANCE_WORKER_FAILED", "안내 생성 또는 결과 확인에 실패했습니다.");
    }
}
