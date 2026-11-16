package com.example.capstone.event.ai.service;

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
public class PythonAiRunner {
    private final boolean enabled;
    private final String python;
    private final String script;
    private final String model;
    private final long timeout;
    private final ObjectMapper mapper;

    public PythonAiRunner(@Value("${app.ai.enabled:true}") boolean enabled,
                          @Value("${app.ai.python-executable:python}") String python,
                          @Value("${app.ai.script:stt/pipeline.py}") String script,
                          @Value("${app.ai.model:gpt-5.6-luna}") String model,
                          @Value("${app.ai.timeout-seconds:150}") long timeout, ObjectMapper mapper) {
        this.enabled = enabled;
        this.script = Path.of(script).toAbsolutePath().normalize().toString();
        this.python = resolvePython(python, Path.of(this.script));
        this.model = model;
        this.timeout = timeout;
        this.mapper = mapper;
    }

    public JsonNode run(Long eventId, String operation, JsonNode input, Path audio) {
        if (!enabled) throw new AiProcessingException(503, "AI_DISABLED", "STT·LLM 연결이 비활성화되어 있습니다.");
        if (!Files.isRegularFile(Path.of(script)))
            throw new AiProcessingException(503, "AI_SCRIPT_UNAVAILABLE", "AI 실행 스크립트를 확인해주세요.");
        Path directory = null;
        Process process = null;
        try {
            directory = Files.createTempDirectory("event-ai-");
            Path data = directory.resolve("input.json");
            Path output = directory.resolve("result.json");
            Files.writeString(data, input.toString());
            List<String> command = new ArrayList<>(List.of(python, script, "--event-id", eventId.toString(),
                    "--mode", operation, "--model", model, "--input", data.toString(), "--output", output.toString()));
            if (audio != null) command.addAll(List.of("--audio", audio.toAbsolutePath().toString()));
            process = startProcess(command);
            if (!process.waitFor(timeout, TimeUnit.SECONDS))
                throw new AiProcessingException(504, "AI_PROCESS_TIMEOUT", "STT·LLM 처리 시간이 초과됐습니다.");
            int exit = process.exitValue();
            if (exit != 0) {
                AiProcessingException failure = readFailure(output, eventId, operation);
                if (failure != null) throw failure;
            }
            if (exit == 2) throw error(422, "유효한 발화가 없거나 입력 한도를 초과했습니다.");
            if (exit == 3) throw error(503, "OPENAI_API_KEY 또는 Python 실행 환경을 확인해주세요.");
            if (exit != 0) throw error(502, "STT·LLM 호출 또는 결과 검증에 실패했습니다.");
            JsonNode result = mapper.readTree(Files.readString(output));
            if (result == null || !result.isObject() || !eventId.toString().equals(result.path("eventId").asString())
                    || !operation.equals(result.path("operation").asString())
                    || (!operation.equals("TRANSCRIBE") && !model.equals(result.path("model").asString()))) {
                throw error(502, "STT·LLM 결과 메타데이터가 일치하지 않습니다.");
            }
            return result;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AiProcessingException(503, "AI_PROCESS_INTERRUPTED", "STT·LLM 처리가 중단됐습니다.");
        } catch (IOException exception) {
            throw new AiProcessingException(503, process == null ? "AI_PROCESS_START_FAILED" : "AI_RESULT_READ_FAILED",
                    "STT·LLM 프로세스를 실행하거나 결과를 읽지 못했습니다.");
        } catch (tools.jackson.core.JacksonException exception) {
            throw error(502, "STT·LLM 결과 형식이 올바르지 않습니다.");
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                try { process.waitFor(2, TimeUnit.SECONDS); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            }
            if (directory != null) {
                try {
                    Files.deleteIfExists(directory.resolve("input.json"));
                    Files.deleteIfExists(directory.resolve("result.json"));
                    Files.deleteIfExists(directory);
                } catch (IOException exception) {
                    org.slf4j.LoggerFactory.getLogger(PythonAiRunner.class).warn("AI temporary file cleanup failed");
                }
            }
        }
    }

    private AiProcessingException readFailure(Path output, Long eventId, String operation) {
        try {
            if (!Files.isRegularFile(output) || Files.size(output) > 16384) return null;
            JsonNode result = mapper.readTree(Files.readString(output));
            if (result == null || !eventId.toString().equals(result.path("eventId").asString())
                    || !operation.equals(result.path("operation").asString())
                    || !model.equals(result.path("model").asString())) return null;
            String code = result.path("errorCode").asString();
            return switch (code) {
                case "OPENAI_KEY_MISSING", "OPENAI_SDK_UNAVAILABLE", "AI_DEPENDENCY_UNAVAILABLE",
                     "STT_DEPENDENCY_UNAVAILABLE", "STT_DECODER_UNAVAILABLE", "STT_VAD_CONFIGURATION_INVALID" ->
                        new AiProcessingException(503, code, "AI 실행 의존성 또는 설정을 확인해주세요.");
                case "OPENAI_TIMEOUT", "STT_AUDIO_DECODE_TIMEOUT" ->
                        new AiProcessingException(504, code, "음성 처리 또는 AI 요청 시간이 초과됐습니다.");
                case "AI_INPUT_INVALID", "STT_AUDIO_DURATION_LIMIT", "STT_UNSUPPORTED_AUDIO" ->
                        new AiProcessingException(422, code, "분석 입력 또는 녹음 형식을 확인해주세요.");
                case "OPENAI_AUTHENTICATION_FAILED", "OPENAI_PERMISSION_DENIED", "OPENAI_RESOURCE_UNAVAILABLE",
                     "OPENAI_RATE_LIMITED", "OPENAI_CONNECTION_FAILED", "OPENAI_UPSTREAM_FAILED", "OPENAI_REQUEST_REJECTED",
                     "STT_AUDIO_DECODE_FAILED", "AI_FILE_IO_FAILED", "AI_INPUT_OR_RESULT_INVALID", "AI_PROCESSING_FAILED" ->
                        new AiProcessingException(502, code, "음성 분석 또는 AI 호출에 실패했습니다. 저장된 실패 코드를 확인해주세요.");
                default -> null;
            };
        } catch (IOException | tools.jackson.core.JacksonException exception) {
            // Invalid diagnostics cannot expose Python stderr, source text or upstream response bodies.
            return null;
        }
    }

    Process startProcess(List<String> command) throws IOException {
        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }

    static String resolvePython(String configured, Path script) {
        // Explicit deployment paths win. The default uses this module's isolated venv if available.
        if (!"python".equals(configured)) return configured;
        String executable = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "Scripts/python.exe" : "bin/python";
        Path local = script.toAbsolutePath().getParent().resolve(".venv").resolve(executable);
        return Files.isRegularFile(local) ? local.toString() : configured;
    }

    private ResponseStatusException error(int status, String reason) {
        return new ResponseStatusException(HttpStatus.valueOf(status), reason);
    }
}
