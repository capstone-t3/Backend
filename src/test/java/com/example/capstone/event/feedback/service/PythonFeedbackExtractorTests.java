package com.example.capstone.event.feedback.service;

import com.example.capstone.event.ai.AiTestSupport;
import com.example.capstone.event.ai.service.EventAiClient;
import com.example.capstone.event.ai.service.PythonAiRunner;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PythonFeedbackExtractorTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private final PythonAiRunner runner = mock(PythonAiRunner.class);
    private final EventAiClient speech = mock(EventAiClient.class);
    private final PythonFeedbackExtractor client = new PythonFeedbackExtractor(runner, speech, json);

    private JsonNode result(String outcome, String quote) {
        var node = json.createObjectNode().put("transcript", "진정됐어요").put("inputType", "TEXT")
                .put("model", "test-model").put("outcome", outcome);
        node.putNull("actualResponse").putNull("responseEvidence");
        if (quote == null) node.putNull("outcomeEvidence"); else node.put("outcomeEvidence", quote);
        return node;
    }

    @BeforeEach
    void setUp() {
        when(runner.run(eq(10L), eq("FEEDBACK"), any(), isNull())).thenReturn(result("EFFECTIVE", "진정됐어요"));
    }

    @Test
    void extractsOnlyFromProvidedTranscript() {
        var result = client.extractText(10L, "진정됐어요");
        assertEquals(EventOutcome.EFFECTIVE, result.outcome());
        assertEquals("진정됐어요", result.outcomeEvidence());
        assertNull(result.actualResponse());
    }

    @Test
    void audioReusesSharedTranscriptionAndExtraction() {
        Path audio = Path.of("watch.wav");
        when(speech.transcribe(10L, null, audio, 0)).thenReturn(AiTestSupport.transcription(null, 0, "진정됐어요"));
        assertEquals(FeedbackInputType.AUDIO, client.extractAudio(10L, audio).inputType());
        verify(speech).transcribe(10L, null, audio, 0);
        verify(runner).run(eq(10L), eq("FEEDBACK"), any(), isNull());
    }

    @Test
    void rejectsUnsupportedOutcome() {
        when(runner.run(eq(10L), eq("FEEDBACK"), any(), isNull())).thenReturn(result("RECOVERED", "진정됐어요"));
        assertEquals(502, assertThrows(ResponseStatusException.class,
                () -> client.extractText(10L, "진정됐어요")).getStatusCode().value());
    }

    @Test
    void rejectsOutcomeWithoutGroundingQuote() {
        when(runner.run(eq(10L), eq("FEEDBACK"), any(), isNull())).thenReturn(result("EFFECTIVE", null));
        assertThrows(ResponseStatusException.class, () -> client.extractText(10L, "진정됐어요"));
    }

    @Test
    void rejectsModifiedTranscript() {
        assertThrows(ResponseStatusException.class, () -> client.extractText(10L, "다른 원문"));
    }

    @Test
    void upstreamFailureIsNotSavedAsUnknown() {
        when(runner.run(eq(10L), eq("FEEDBACK"), any(), isNull())).thenThrow(
                new ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY, "upstream failure"));
        assertThrows(ResponseStatusException.class, () -> client.extractText(10L, "진정됐어요"));
    }
}
