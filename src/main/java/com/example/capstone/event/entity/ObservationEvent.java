package com.example.capstone.event.entity;

import com.example.capstone.session.entity.ObservationSession;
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
}
