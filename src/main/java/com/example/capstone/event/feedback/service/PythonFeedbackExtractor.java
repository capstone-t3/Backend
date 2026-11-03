package com.example.capstone.event.feedback.service;

import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class PythonFeedbackExtractor implements FeedbackExtractor {

    private final boolean enabled;
    private final String python;
    private final String script;
    private final String model;
    private final long timeoutSeconds;
    private final ObjectMapper objectMapper;

    public PythonFeedbackExtractor(
            @Value("${app.feedback.enabled:false}") boolean enabled,
            @Value("${app.feedback.python-executable:python}") String python,
            @Value("${app.feedback.script:stt/feedback.py}") String script,
            @Value("${app.feedback.model:gpt-4.1-mini}") String model,
            @Value("${app.feedback.timeout-seconds:270}") long timeoutSeconds,
            ObjectMapper objectMapper
    ) {
        this.enabled = enabled;
        this.python = python;
        this.script = Path.of(script).toAbsolutePath().normalize().toString();
        this.model = model;
        this.timeoutSeconds = timeoutSeconds;
        this.objectMapper = objectMapper;
    }

    @Override
    public Result extractText(Long eventId, String text) {
        return run(eventId, text, null);
    }

    @Override
    public Result extractAudio(Long eventId, Path audio) {
        return run(eventId, null, audio);
    }

    private Result run(Long eventId, String text, Path audio) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "피드백 추출 기능이 비활성화되어 있습니다.");
        }
        Path directory = null;
        Process process = null;
        try {
            directory = Files.createTempDirectory("event-feedback-result-");
            Path output = directory.resolve("result.json");
            List<String> command = new ArrayList<>(List.of(python, script,
                    "--event-id", eventId.toString(), "--model", model, "--output", output.toString()));
            if (audio != null) {
                command.addAll(List.of("--audio", audio.toAbsolutePath().toString()));
            } else {
                Path input = directory.resolve("input.txt");
                Files.writeString(input, text);
                command.addAll(List.of("--text-file", input.toString()));
            }
            process = startProcess(command);
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "피드백 분석 시간이 초과됐습니다.");
            }
            int exit = process.exitValue();
            if (exit == 2) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "피드백에서 유효한 발화를 확인하지 못했거나 길이가 초과됐습니다.");
            }
            if (exit == 3) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "피드백 분석 실행 환경을 확인해주세요.");
            }
            if (exit != 0) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 전사 또는 추출에 실패했습니다.");
            }
            JsonNode json = objectMapper.readTree(Files.readString(output));
            if (json == null || !json.isObject() || !json.path("eventId").isString()
                    || !eventId.toString().equals(json.path("eventId").asString())
                    || !model.equals(json.path("model").asString())) {
                throw new IllegalArgumentException("Feedback result metadata mismatch");
            }
            FeedbackInputType inputType = audio == null ? FeedbackInputType.TEXT : FeedbackInputType.AUDIO;
            if (!inputType.name().equals(json.path("inputType").asString())) {
                throw new IllegalArgumentException("Feedback result input type mismatch");
            }
            String transcript = requiredText(json, "transcript");
            if (text != null && !text.equals(transcript)) {
                throw new IllegalArgumentException("Feedback result transcript mismatch");
            }
            return new Result(transcript, nullableText(json, "actualResponse"),
                    EventOutcome.valueOf(requiredText(json, "outcome")), nullableText(json, "responseEvidence"),
                    nullableText(json, "outcomeEvidence"), model, inputType);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "피드백 처리가 중단됐습니다.");
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "피드백 분석 프로세스를 실행하거나 결과를 읽지 못했습니다.");
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 추출 결과가 유효하지 않습니다.");
        } catch (tools.jackson.core.JacksonException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 추출 결과 형식이 올바르지 않습니다.");
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                try {
                    process.waitFor(2, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            if (directory != null) {
                cleanup(directory);
            }
        }
    }

    private String requiredText(JsonNode json, String name) {
        if (!json.path(name).isString()) {
            throw new IllegalArgumentException("Missing text result field");
        }
        return json.path(name).asString();
    }

    private String nullableText(JsonNode json, String name) {
        JsonNode value = json.path(name);
        if (value.isNull()) {
            return null;
        }
        return requiredText(json, name);
    }

    Process startProcess(List<String> command) throws IOException {
        return new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }

    private void cleanup(Path directory) {
        try {
            Files.deleteIfExists(directory.resolve("input.txt"));
            Files.deleteIfExists(directory.resolve("result.json"));
            Files.deleteIfExists(directory);
        } catch (IOException exception) {
            org.slf4j.LoggerFactory.getLogger(PythonFeedbackExtractor.class).warn("Feedback temporary result cleanup failed");
        }
    }
}
