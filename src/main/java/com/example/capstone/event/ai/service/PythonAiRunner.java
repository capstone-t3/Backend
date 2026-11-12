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
        if (!enabled) throw error(503, "STT·LLM 연결이 비활성화되어 있습니다.");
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
            if (!process.waitFor(timeout, TimeUnit.SECONDS)) throw error(504, "STT·LLM 처리 시간이 초과됐습니다.");
            int exit = process.exitValue();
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
            throw error(503, "STT·LLM 처리가 중단됐습니다.");
        } catch (IOException exception) {
            throw error(503, "STT·LLM 프로세스를 실행하거나 결과를 읽지 못했습니다.");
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
