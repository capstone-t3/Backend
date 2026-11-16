package com.example.capstone.event.ai.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PythonAiRunnerTests {
    @Test
    void defaultInterpreterUsesModuleVenvAndExplicitOverrideWins() throws Exception {
        Path module = Files.createTempDirectory("python-module-");
        try {
            String executable = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win")
                    ? "Scripts/python.exe" : "bin/python";
            Path python = module.resolve(".venv").resolve(executable);
            Files.createDirectories(python.getParent());
            Files.createFile(python);
            assertEquals(python.toString(), PythonAiRunner.resolvePython("python", module.resolve("pipeline.py")));
            assertEquals("/custom/python", PythonAiRunner.resolvePython("/custom/python", module.resolve("pipeline.py")));
            Files.delete(python);
            Files.delete(python.getParent());
            Files.delete(module.resolve(".venv"));
            assertEquals("python", PythonAiRunner.resolvePython("python", module.resolve("pipeline.py")));
        } finally {
            Files.delete(module);
        }
    }
    private final JsonMapper json = JsonMapper.builder().build();
    private PythonAiRunner client(boolean enabled) {
        return spy(new PythonAiRunner(enabled, "python", "stt/pipeline.py", "test-model", 150, json));
    }
    private Process process(int exit) throws Exception {
        Process process = mock(Process.class);
        when(process.waitFor(150, TimeUnit.SECONDS)).thenReturn(true);
        when(process.exitValue()).thenReturn(exit);
        return process;
    }

    @Test
    void oneSharedRunnerUsesFilesAndCleansUpWithoutLoggingOriginalText() throws Exception {
        PythonAiRunner client = client(true);
        Process process = process(0);
        AtomicReference<Path> directory = new AtomicReference<>();
        doAnswer(call -> {
            List<String> command = call.getArgument(0);
            assertFalse(command.contains("개인 원문"));
            Path input = Path.of(command.get(command.indexOf("--input") + 1));
            directory.set(input.getParent());
            assertTrue(Files.readString(input).contains("개인 원문"));
            Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)),
                    "{\"eventId\":\"10\",\"operation\":\"SITUATION\",\"model\":\"test-model\"}");
            return process;
        }).when(client).startProcess(anyList());
        client.run(10L, "SITUATION", json.createObjectNode().put("text", "개인 원문"), null);
        assertFalse(Files.exists(directory.get()));
    }

    @Test
    void disabledRuntimeDoesNotPretendSuccess() throws Exception {
        PythonAiRunner client = client(false);
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> client.run(10L, "SITUATION", json.createObjectNode(), null)).getStatusCode().value());
        verify(client, never()).startProcess(anyList());
    }

    @Test
    void failedInputAndMissingRuntimeHaveSeparateErrors() throws Exception {
        for (int[] pair : new int[][] {{1, 502}, {2, 422}, {3, 503}}) {
            PythonAiRunner client = client(true);
            doReturn(process(pair[0])).when(client).startProcess(anyList());
            assertEquals(pair[1], assertThrows(ResponseStatusException.class,
                    () -> client.run(10L, "SITUATION", json.createObjectNode(), null)).getStatusCode().value());
        }
    }

    @Test
    void structuredDiagnosticsKeepSafeCodesAndHttpSemantics() throws Exception {
        for (Object[] pair : new Object[][] {{"STT_AUDIO_DECODE_FAILED", 502}, {"STT_DEPENDENCY_UNAVAILABLE", 503},
                {"OPENAI_RATE_LIMITED", 502}, {"OPENAI_TIMEOUT", 504}, {"OPENAI_PERMISSION_DENIED", 502}}) {
            PythonAiRunner client = client(true);
            doAnswer(call -> {
                List<String> command = call.getArgument(0);
                Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)),
                        "{\"eventId\":\"28\",\"operation\":\"TRANSCRIBE\",\"model\":\"test-model\",\"errorCode\":\"" + pair[0] + "\"}");
                return process(1);
            }).when(client).startProcess(anyList());
            AiProcessingException failure = assertThrows(AiProcessingException.class,
                    () -> client.run(28L, "TRANSCRIBE", json.createObjectNode(), null));
            assertEquals(pair[0], failure.getFailureCode());
            assertEquals(pair[1], failure.getStatusCode().value());
            assertEquals(pair[0], AiProcessingException.codeOf(failure));
        }
    }

    @Test
    void untrustedDiagnosticCodesAndMismatchedEventIdsAreIgnored() throws Exception {
        for (String value : new String[] {"{\"eventId\":\"28\",\"operation\":\"TRANSCRIBE\",\"model\":\"test-model\",\"errorCode\":\"private transcript\"}",
                "{\"eventId\":\"99\",\"operation\":\"TRANSCRIBE\",\"model\":\"test-model\",\"errorCode\":\"STT_DEPENDENCY_UNAVAILABLE\"}"}) {
            PythonAiRunner client = client(true);
            doAnswer(call -> {
                List<String> command = call.getArgument(0);
                Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)), value);
                return process(1);
            }).when(client).startProcess(anyList());
            ResponseStatusException failure = assertThrows(ResponseStatusException.class,
                    () -> client.run(28L, "TRANSCRIBE", json.createObjectNode(), null));
            assertEquals("HTTP_502", AiProcessingException.codeOf(failure));
            assertFalse(failure.getReason().contains("private transcript"));
        }
    }

    @Test
    void timeoutKillsProcess() throws Exception {
        PythonAiRunner client = client(true);
        Process process = mock(Process.class);
        when(process.isAlive()).thenReturn(true);
        doReturn(process).when(client).startProcess(anyList());
        assertEquals(504, assertThrows(ResponseStatusException.class,
                () -> client.run(10L, "SITUATION", json.createObjectNode(), null)).getStatusCode().value());
        verify(process).destroyForcibly();
    }

    @Test
    void malformedOrMismatchedResultsAreRejected() throws Exception {
        for (String result : new String[] {"not json", "{}", "{\"eventId\":\"11\",\"operation\":\"SITUATION\",\"model\":\"test-model\"}"}) {
            PythonAiRunner client = client(true);
            Process process = process(0);
            doAnswer(call -> {
                List<String> command = call.getArgument(0);
                Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)), result);
                return process;
            }).when(client).startProcess(anyList());
            assertEquals(502, assertThrows(ResponseStatusException.class,
                    () -> client.run(10L, "SITUATION", json.createObjectNode(), null)).getStatusCode().value());
        }
    }
}
