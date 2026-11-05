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

    @Bean
    public EventAiClient eventAiClient() {
        EventAiClient client = mock(EventAiClient.class);
        when(client.inferSituation(anyLong(), nullable(JsonNode.class), nullable(String.class))).thenAnswer(call -> {
            JsonNode incident = call.getArgument(1);
            String guardian = call.getArgument(2);
            String quote = guardian != null && !guardian.isBlank() ? guardian : incident == null ? "" : incident.path("text").asString();
            return situation("상황 재정리", quote, guardian != null && !guardian.isBlank() ? "GUARDIAN_DESCRIPTION" : "INCIDENT_TRANSCRIPT");
        });
        return client;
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
