package com.example.capstone.event.ai.dto;

import com.example.capstone.event.ai.entity.EventAiRecord;
import lombok.AllArgsConstructor;
import lombok.Getter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;

@Getter
@AllArgsConstructor
public class AiRecordResponse {
    private final Long id;
    private final String inputKind;
    private final EventAiRecord.Status status;
    private final String stage;
    private final String failureCode;
    private final Long clipStartOffsetMs;
    private final String sourceText;
    private final String transcript;
    private final JsonNode transcription;
    private final String title;
    private final String detail;
    private final JsonNode aiResult;
    private final Boolean insufficientInformation;
    private final String insufficiencyReason;
    private final EventAiRecord.Match confirmation;
    private final Instant confirmedAt;
    private final boolean current;
    private final JsonNode environmentalAudio;
    private final JsonNode situationInput;
    private final Instant recordingStartedAt;
    private final Instant recordingEndedAt;
    private final Instant uploadedAt;
    private final Instant processingStartedAt;
    private final Boolean declaredWindowComplete;

    public static AiRecordResponse from(EventAiRecord record, long contextVersion) {
        if (record == null) return null;
        JsonMapper mapper = JsonMapper.builder().build();
        return new AiRecordResponse(record.getId(), record.getKind().name(), record.getStatus(), record.getStage(),
                record.getFailureCode(), record.getClipStartOffsetMs(), record.getSourceText(), record.getTranscriptText(),
                record.getTranscriptionJson() == null ? null : mapper.readTree(record.getTranscriptionJson()),
                record.getTitle(), record.getDetail(), record.getResultJson() == null ? null : mapper.readTree(record.getResultJson()),
                record.getInsufficientInformation(), record.getInsufficiencyReason(), record.getConfirmation(), record.getConfirmedAt(),
                record.getContextVersion() != null && record.getContextVersion() == contextVersion,
                record.getEnvironmentalAudioJson() == null ? null : mapper.readTree(record.getEnvironmentalAudioJson()),
                record.getSituationInputJson() == null ? null : mapper.readTree(record.getSituationInputJson()),
                record.getRecordingStartedAt(), record.getRecordingEndedAt(), record.getUploadedAt(),
                record.getProcessingStartedAt(), record.getDeclaredWindowComplete());
    }
}
