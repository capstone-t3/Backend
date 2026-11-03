package com.example.capstone.event.feedback.service;

import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PythonFeedbackExtractorTests {

    @TempDir
    Path directory;

    private static final String RESULT = """
            {"eventId":"10","inputType":"TEXT","transcript":"진정됐어요",
             "actualResponse":null,"responseEvidence":null,"outcome":"EFFECTIVE",
             "outcomeEvidence":"진정됐어요","model":"test-model"}
            """;

    private PythonFeedbackExtractor client(boolean enabled) {
        return spy(new PythonFeedbackExtractor(enabled, "python", "stt/feedback.py", "test-model", 270,
                JsonMapper.builder().build()));
    }

    private Process process(int exitCode) throws Exception {
        Process process = mock(Process.class);
        when(process.waitFor(270, TimeUnit.SECONDS)).thenReturn(true);
        when(process.exitValue()).thenReturn(exitCode);
        return process;
    }

    @Test
    void passesTextInFileNotCommandAndParsesResultThenCleansFiles() throws Exception {
        PythonFeedbackExtractor client = client(true);
        Process process = process(0);
        AtomicReference<Path> workDirectory = new AtomicReference<>();
        doAnswer(invocation -> {
            List<String> command = invocation.getArgument(0);
            assertFalse(command.contains("진정됐어요"));
            Path input = Path.of(command.get(command.indexOf("--text-file") + 1));
            assertEquals("진정됐어요", Files.readString(input));
            workDirectory.set(input.getParent());
            assertEquals("10", command.get(command.indexOf("--event-id") + 1));
            Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)), RESULT);
            return process;
        }).when(client).startProcess(anyList());
        FeedbackExtractor.Result result = client.extractText(10L, "진정됐어요");
        assertEquals(EventOutcome.EFFECTIVE, result.outcome());
        assertNull(result.actualResponse());
        assertEquals("진정됐어요", result.outcomeEvidence());
        assertFalse(Files.exists(workDirectory.get()));
    }

    @Test
    void sendsAudioPathAndPreservesInputRecording() throws Exception {
        PythonFeedbackExtractor client = client(true);
        Process process = process(0);
        Path audio = directory.resolve("watch clip.wav");
        Files.write(audio, new byte[] {1});
        doAnswer(invocation -> {
            List<String> command = invocation.getArgument(0);
            assertEquals(audio.toString(), command.get(command.indexOf("--audio") + 1));
            Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)), RESULT.replace("TEXT", "AUDIO"));
            return process;
        }).when(client).startProcess(anyList());
        assertEquals(FeedbackInputType.AUDIO, client.extractAudio(10L, audio).inputType());
        assertTrue(Files.exists(audio));
    }

    @Test
    void rejectsWrongEventUnsupportedOutcomeMissingEvidenceOrMalformedJson() throws Exception {
        for (String invalid : new String[] {RESULT.replace("\"10\"", "\"11\""),
                RESULT.replace("EFFECTIVE", "RECOVERED"),
                RESULT.replace("\"outcomeEvidence\":\"진정됐어요\"", "\"outcomeEvidence\":null"),
                RESULT.replace("\"transcript\":\"진정됐어요\"", "\"transcript\":\"다른 원문\""),
                "not json", "{}"}) {
            PythonFeedbackExtractor client = client(true);
            Process process = process(0);
            doAnswer(invocation -> {
                List<String> command = invocation.getArgument(0);
                Files.writeString(Path.of(command.get(command.indexOf("--output") + 1)), invalid);
                return process;
            }).when(client).startProcess(anyList());
            ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                    () -> client.extractText(10L, "진정됐어요"));
            assertEquals(502, exception.getStatusCode().value());
        }
    }

    @Test
    void mapsProcessFailuresToUsefulHttpErrors() throws Exception {
        int[][] cases = {{1, 502}, {2, 422}, {3, 503}};
        for (int[] testCase : cases) {
            PythonFeedbackExtractor client = client(true);
            doReturn(process(testCase[0])).when(client).startProcess(anyList());
            ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                    () -> client.extractText(10L, "진정됐어요"));
            assertEquals(testCase[1], exception.getStatusCode().value());
        }
    }

    @Test
    void timesOutAndKillsProcess() throws Exception {
        PythonFeedbackExtractor client = client(true);
        Process process = mock(Process.class);
        when(process.isAlive()).thenReturn(true);
        doReturn(process).when(client).startProcess(anyList());
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> client.extractText(10L, "진정됐어요"));
        assertEquals(504, exception.getStatusCode().value());
        verify(process).destroyForcibly();
    }

    @Test
    void disabledOrMissingRuntimeDoesNotPretendSuccess() throws Exception {
        PythonFeedbackExtractor disabled = client(false);
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> disabled.extractText(10L, "진정됐어요"));
        assertEquals(503, exception.getStatusCode().value());
        verify(disabled, never()).startProcess(anyList());
        PythonFeedbackExtractor missing = client(true);
        doThrow(new IOException("missing runtime")).when(missing).startProcess(anyList());
        exception = assertThrows(ResponseStatusException.class, () -> missing.extractText(10L, "진정됐어요"));
        assertEquals(503, exception.getStatusCode().value());
    }
}
