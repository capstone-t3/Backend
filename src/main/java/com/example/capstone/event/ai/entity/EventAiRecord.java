package com.example.capstone.event.ai.entity;

import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.ObservationEvent;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import java.time.Instant;

@Entity
@Table(name = "event_ai_records", indexes = {
        @Index(name = "idx_ai_event_id", columnList = "event_id, id"),
        @Index(name = "idx_ai_status_id", columnList = "status, id")})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventAiRecord {
    public enum Status { WAITING_CONFIRMATION, QUEUED, SKIPPED, PROCESSING, COMPLETED, FAILED }
    public enum Match { PENDING, MATCHED, NOT_MATCHED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private ObservationEvent event;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private AiInputKind kind;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status;
    @Column(nullable = false)
    private String stage;
    private String failureCode;
    private String storedFilename;
    private Long clipStartOffsetMs;
    private Instant recordingStartedAt;
    private Instant recordingEndedAt;
    private String originalSha256;
    private Boolean declaredWindowComplete;
    private Instant processingStartedAt;
    private Instant uploadedAt;
    @Column(columnDefinition = "TEXT")
    private String sourceText;
    @Column(columnDefinition = "LONGTEXT")
    private String transcriptText;
    @Column(columnDefinition = "LONGTEXT")
    private String transcriptionJson;
    @Column(columnDefinition = "LONGTEXT")
    private String environmentalAudioJson;
    @Column(columnDefinition = "LONGTEXT")
    private String situationInputJson;
    @Column(columnDefinition = "LONGTEXT")
    private String resultJson;
    @Column(length = 200)
    private String title;
    @Column(columnDefinition = "TEXT")
    private String detail;
    private Boolean insufficientInformation;
    @Column(columnDefinition = "TEXT")
    private String insufficiencyReason;
    private String model;
    @Enumerated(EnumType.STRING)
    private Match confirmation;
    private Instant confirmedAt;
    private Long contextVersion;
    @Enumerated(EnumType.STRING)
    private EventStatus previousEventStatus;
    private Instant createdAt;
    private Instant completedAt;

    public static EventAiRecord start(ObservationEvent event, AiInputKind kind, String text, String filename, Long offset, long version) {
        EventAiRecord record = new EventAiRecord();
        record.event = event;
        record.kind = kind;
        record.sourceText = text;
        record.storedFilename = filename;
        record.clipStartOffsetMs = offset;
        record.contextVersion = version;
        record.previousEventStatus = event.getStatus();
        record.status = Status.PROCESSING;
        record.stage = kind == AiInputKind.INCIDENT_AUDIO ? "ENVIRONMENT" : kind == AiInputKind.GUARDIAN_TEXT ? "SITUATION" : kind == AiInputKind.FEEDBACK_TEXT ? "FEEDBACK" : "STT";
        record.createdAt = Instant.now();
        record.processingStartedAt = record.createdAt;
        if (kind == AiInputKind.INCIDENT_AUDIO && filename != null) record.uploadedAt = record.createdAt;
        return record;
    }

    public static EventAiRecord stored(ObservationEvent event, String filename, long offset,
            Instant start, Instant end, String sha256, boolean completeWindow) {
        EventAiRecord record = start(event, AiInputKind.INCIDENT_AUDIO, null, filename, offset, 0);
        record.contextVersion = null;
        record.processingStartedAt = null;
        record.recordingStartedAt = start;
        record.recordingEndedAt = end;
        record.originalSha256 = sha256;
        record.declaredWindowComplete = completeWindow;
        record.status = Status.WAITING_CONFIRMATION;
        record.stage = "WAITING_CONFIRMATION";
        record.reflectInitialConfirmation(event.getInitialConfirmation());
        return record;
    }

    public void reflectInitialConfirmation(com.example.capstone.event.entity.InitialConfirmation confirmation) {
        if (status != Status.WAITING_CONFIRMATION && status != Status.QUEUED) return;
        if (confirmation == com.example.capstone.event.entity.InitialConfirmation.DISTRESS_CONFIRMED) {
            status = Status.QUEUED;
            stage = "QUEUED";
        } else if (confirmation == com.example.capstone.event.entity.InitialConfirmation.FALSE_ALARM) {
            status = Status.SKIPPED;
            stage = "SKIPPED_FALSE_ALARM";
            completedAt = Instant.now();
        }
    }

    public void activate(long version, EventStatus previousStatus) {
        if (status != Status.QUEUED) throw new IllegalStateException("녹음이 분석 대기 상태가 아닙니다.");
        status = Status.PROCESSING;
        stage = "ENVIRONMENT";
        contextVersion = version;
        previousEventStatus = previousStatus;
        processingStartedAt = Instant.now();
    }

    public void copyRecordingMetadata(EventAiRecord previous) {
        recordingStartedAt = previous.recordingStartedAt;
        recordingEndedAt = previous.recordingEndedAt;
        originalSha256 = previous.originalSha256;
        declaredWindowComplete = previous.declaredWindowComplete;
        uploadedAt = previous.uploadedAt;
    }

    public void transcribed(JsonNode result) {
        transcriptText = result.path("text").asString();
        transcriptionJson = result.toString();
        stage = kind.isFeedback() ? "FEEDBACK" : "SITUATION";
    }

    public void recordEnvironment(JsonNode result) {
        environmentalAudioJson = result.toString();
        stage = transcriptionJson == null ? "STT" : "SITUATION";
    }
    public void recordSituationInput(JsonNode input) { situationInputJson = input.toString(); }
    public void awaitEnvironment() { stage = "ENVIRONMENT"; }
    public void awaitHighlight() { stage = "HIGHLIGHT"; }

    public void completeHighlight(JsonNode result) {
        refreshHighlight(result);
        completed();
    }

    public void refreshHighlight(JsonNode result) { resultJson = result.toString(); }

    public void completeSituation(JsonNode result) {
        resultJson = result.toString();
        title = result.path("title").asString();
        detail = result.path("detail").asString();
        insufficientInformation = result.path("insufficientInformation").asBoolean();
        insufficiencyReason = result.path("insufficiencyReason").isNull() ? null : result.path("insufficiencyReason").asString();
        model = result.path("model").asString();
        confirmation = Match.PENDING;
        completed();
    }

    public void completeFeedback(String json, String model) {
        this.resultJson = json;
        this.model = model;
        completed();
    }

    private void completed() {
        status = Status.COMPLETED;
        completedAt = Instant.now();
    }

    public void fail(String code) {
        status = Status.FAILED;
        failureCode = code;
        completedAt = Instant.now();
    }

    public void confirm(boolean matches) {
        confirmation = matches ? Match.MATCHED : Match.NOT_MATCHED;
        confirmedAt = Instant.now();
    }
}
