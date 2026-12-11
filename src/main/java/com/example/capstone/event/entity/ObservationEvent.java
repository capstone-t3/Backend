package com.example.capstone.event.entity;

import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.event.ai.entity.EventAiRecord;
import com.example.capstone.event.ai.entity.AiInputKind;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "observation_events", indexes = {
        @Index(name = "idx_event_session_detected_at", columnList = "session_id, detected_at")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ObservationEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false)
    private ObservationSession session;

    @Column(name = "detected_at", nullable = false, updatable = false)
    private Instant detectedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EventStatus status;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(name = "guardian_context", columnDefinition = "TEXT")
    private String guardianContext;

    @Column(name = "actual_response", columnDefinition = "TEXT")
    private String actualResponse;

    @Enumerated(EnumType.STRING)
    private EventOutcome outcome;

    @Enumerated(EnumType.STRING)
    private InitialConfirmation initialConfirmation;

    private Instant initiallyConfirmedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "incident_input_id")
    private EventAiRecord incidentInput;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "current_situation_id")
    private EventAiRecord currentSituation;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "latest_ai_attempt_id")
    private EventAiRecord latestAiAttempt;
    private Long contextVersion;

    public static ObservationEvent detect(ObservationSession session, Instant detectedAt) {
        ObservationEvent event = new ObservationEvent();
        event.session = session;
        event.detectedAt = detectedAt;
        event.status = EventStatus.DETECTED;
        return event;
    }

    public void updateContext(String guardianContext) {
        this.guardianContext = guardianContext;
    }

    public void recordFeedback(String actualResponse, EventOutcome outcome) {
        this.actualResponse = actualResponse;
        this.outcome = outcome;
    }

    public void confirmInitially(InitialConfirmation confirmation) {
        if (initialConfirmation == null || initialConfirmation == InitialConfirmation.UNCERTAIN && confirmation != initialConfirmation) {
            initialConfirmation = confirmation;
            initiallyConfirmedAt = Instant.now();
        }
        if (incidentInput != null) incidentInput.reflectInitialConfirmation(initialConfirmation);
    }

    public void storeIncidentInput(EventAiRecord recording) { incidentInput = recording; }

    public void requireDistressConfirmation() {
        if (initialConfirmation != InitialConfirmation.DISTRESS_CONFIRMED) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "보호자의 스트레스 상황 확인 후 분석할 수 있습니다.");
        }
    }

    public long contextVersion() { return contextVersion == null ? 0 : contextVersion; }

    public void startAiAttempt(EventAiRecord record) {
        latestAiAttempt = record;
        if (!record.getKind().isFeedback()) {
            contextVersion = record.getContextVersion();
            summary = null;
            status = EventStatus.ANALYZING;
        }
        if (record.getKind() == AiInputKind.INCIDENT_AUDIO) incidentInput = record;
        if (record.getKind() == AiInputKind.GUARDIAN_TEXT) guardianContext = record.getSourceText();
    }

    public void applySituation(EventAiRecord record) {
        currentSituation = record;
        summary = record.getTitle();
        status = EventStatus.AWAITING_CONFIRMATION;
    }

    public void awaitGuardianContext() {
        currentSituation = null;
        status = EventStatus.AWAITING_CONFIRMATION;
    }

    public void finishSituationConfirmation(boolean matches) {
        status = matches ? EventStatus.CONTEXT_CONFIRMED : EventStatus.AWAITING_CONFIRMATION;
    }

    public void startGuidance() { status = EventStatus.GENERATING_GUIDANCE; }
    public void finishGuidance(boolean ready) { status = ready ? EventStatus.GUIDANCE_READY : EventStatus.GUIDANCE_WITHHELD; }
    public void failGuidance(EventStatus previous) {
        if (status == EventStatus.GENERATING_GUIDANCE) status = previous;
    }

    public void restoreAiFailure(EventAiRecord record) {
        if (!record.getKind().isFeedback()) status = record.getPreviousEventStatus();
    }
}
