package com.example.capstone.event.ai;

import com.example.capstone.event.ai.service.*;
import com.example.capstone.event.feedback.service.FeedbackAudioFiles;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@TestConfiguration
@Import({EventAiStore.class, SituationService.class, FeedbackAudioFiles.class, IncidentAudioStorage.class})
public class AiTestSupport {
    public static final JsonMapper JSON = JsonMapper.builder().build();

    @Bean public IncidentHighlightSelector incidentHighlightSelector() {
        IncidentHighlightSelector selector = mock(IncidentHighlightSelector.class);
        when(selector.select(any())).thenAnswer(call -> highlight(call.<EventAiStore.Job>getArgument(0).offset()));
        return selector;
    }

    static JsonNode highlight(long offset) {
        var result = JSON.createObjectNode().put("status", "FALLBACK_BEFORE_DETECTION");
        var clip = result.putObject("highlight").put("startOffsetMs", offset).put("endOffsetMs", offset + 3000);
        clip.putArray("reasons").addObject().put("type", "BEFORE_DETECTION").put("label", "감지 직전")
                .put("startOffsetMs", offset).put("endOffsetMs", offset + 3000);
        return result;
    }

    @Bean
    public EventAiClient eventAiClient() {
        EventAiClient client = mock(EventAiClient.class);
        environmentalSituationBridge(client);
        when(client.inferSituation(anyLong(), nullable(JsonNode.class), nullable(String.class))).thenAnswer(call -> {
            JsonNode incident = call.getArgument(1);
            String guardian = call.getArgument(2);
            String quote = guardian != null && !guardian.isBlank() ? guardian : incident == null ? "" : incident.path("text").asString();
            return situation("상황 재정리", quote, guardian != null && !guardian.isBlank() ? "GUARDIAN_DESCRIPTION" : "INCIDENT_TRANSCRIPT");
        });
        return client;
    }

    public static void environmentalSituationBridge(EventAiClient client) {
        when(client.inferSituation(anyLong(), nullable(JsonNode.class), nullable(String.class), nullable(JsonNode.class)))
                .thenAnswer(call -> client.inferSituation(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
    }

    @Bean public EnvironmentalAudioAnalyzer environmentalAudioAnalyzer() {
        EnvironmentalAudioAnalyzer analyzer = mock(EnvironmentalAudioAnalyzer.class);
        when(analyzer.analyze(anyLong(), anyLong(), any(), anyLong())).thenAnswer(call ->
                environmental(call.getArgument(1), call.getArgument(3), EnvironmentalAudioValidation.sha256(call.getArgument(2))));
        return analyzer;
    }

    public static tools.jackson.databind.node.ObjectNode environmental(Long sessionId, long offset, String hash) {
        var result = JSON.createObjectNode().put("model", "yamnet/1").put("status", "ANALYZED").putNull("failureCode")
                .put("inputSha256", hash).put("sessionId", sessionId.toString()).put("timebase", "SESSION_RELATIVE")
                .put("clipStartOffsetMs", offset).put("clipEndOffsetMs", offset + 3000)
                .put("sampleRateHz", 16000).put("windowMs", 960).put("hopMs", 480)
                .put("scoreMeaning", "MODEL_ACTIVATION_NOT_PROBABILITY").put("scoreAggregation", "MAX_OVER_INCLUDED_FRAMES")
                .put("candidateThreshold", 0.2).put("topKPerFrame", 3).put("maxCandidates", 100)
                .put("silenceThresholdDbfs", -60.0).put("rmsDbfs", -20.0).put("modelExecuted", true).put("truncated", false);
        result.putArray("candidates").addObject().put("classIndex", 35).put("className", "Whistling")
                .put("startOffsetMs", offset).put("endOffsetMs", offset + 960).put("score", 0.8).put("frameCount", 1);
        return result;
    }

    public static JsonNode situation(String title, String quote, String source) {
        var json = JSON.createObjectNode().put("title", title).put("detail", quote.isBlank() ? "정보가 부족합니다." : quote)
                .put("model", "test-model").put("insufficientInformation", quote.isBlank());
        if (quote.isBlank()) json.put("insufficiencyReason", "원문 정보 부족");
        else json.putNull("insufficiencyReason");
        var evidence = json.putArray("evidence");
        if (!quote.isBlank()) evidence.addObject().put("source", source).put("quote", quote);
        return json;
    }

    public static JsonNode transcription(Long sessionId, long offset, String text) {
        var json = JSON.createObjectNode().put("model", "whisper-1").put("text", text)
                .put("status", text.isBlank() ? "NO_SPEECH_DETECTED" : "TRANSCRIBED")
                .put("clipStartOffsetMs", offset).put("clipEndOffsetMs", offset + 3000)
                .put("timebase", sessionId == null ? "RECORDING_RELATIVE" : "SESSION_RELATIVE");
        if (sessionId != null) json.put("sessionId", sessionId.toString());
        var segments = json.putArray("segments");
        if (!text.isBlank()) segments.addObject().put("text", text).put("speaker", "UNKNOWN")
                .put("startOffsetMs", offset).put("endOffsetMs", offset + 3000);
        return json;
    }
}
