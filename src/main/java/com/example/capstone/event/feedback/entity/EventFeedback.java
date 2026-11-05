package com.example.capstone.event.feedback.entity;

import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.feedback.service.FeedbackExtractor;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "event_feedback", indexes = @Index(name = "idx_feedback_event_id", columnList = "event_id, id"),
        uniqueConstraints = @UniqueConstraint(name = "uk_feedback_event", columnNames = "event_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventFeedback {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private ObservationEvent event;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FeedbackInputType inputType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String transcript;

    @Column(columnDefinition = "TEXT")
    private String actualResponse;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EventOutcome outcome;

    @Column(columnDefinition = "TEXT")
    private String responseEvidence;

    @Column(columnDefinition = "TEXT")
    private String outcomeEvidence;

    @Column(nullable = false, length = 100)
    private String extractionModel;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public static EventFeedback from(ObservationEvent event, FeedbackExtractor.Result result) {
        EventFeedback feedback = new EventFeedback();
        feedback.event = event;
        feedback.inputType = result.inputType();
        feedback.transcript = result.transcript();
        feedback.actualResponse = result.actualResponse();
        feedback.outcome = result.outcome();
        feedback.responseEvidence = result.responseEvidence();
        feedback.outcomeEvidence = result.outcomeEvidence();
        feedback.extractionModel = result.model();
        feedback.createdAt = Instant.now();
        return feedback;
    }
}
