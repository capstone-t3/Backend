package com.example.capstone.event.guidance.entity;

import com.example.capstone.event.entity.ObservationEvent;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Entity
@Table(name = "event_guidance")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventGuidance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false, unique = true)
    private ObservationEvent event;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private GuidanceStatus status;

    @OneToMany(mappedBy = "guidance", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderColumn(name = "candidate_order")
    private List<GuidanceCandidate> candidates = new ArrayList<>();

    @Column(columnDefinition = "TEXT")
    private String withheldReason;

    @Column(columnDefinition = "TEXT")
    private String summarySnapshot;

    @Column(columnDefinition = "TEXT")
    private String guardianContextSnapshot;

    private Long situationIdSnapshot;
    private Long contextVersionSnapshot;
    @Column(columnDefinition = "LONGTEXT") private String profileSnapshot;
    @Column(columnDefinition = "TEXT") private String situationSummary;
    @Column(columnDefinition = "TEXT") private String questionsJson;
    @Column(columnDefinition = "TEXT") private String actionPlanJson;
    private java.time.Instant generatedAt;

    public void replaceWith(EventGuidance replacement) {
        status = replacement.status;
        withheldReason = replacement.withheldReason;
        summarySnapshot = replacement.summarySnapshot;
        guardianContextSnapshot = replacement.guardianContextSnapshot;
        candidates.clear();
        for (GuidanceCandidate candidate : replacement.candidates) {
            candidate.attachReplacement(this);
            candidates.add(candidate);
        }
    }

    public void recordGeneration(String profile, String summary, String questions, String actionPlan) {
        profileSnapshot = profile;
        situationSummary = summary;
        questionsJson = questions;
        actionPlanJson = actionPlan;
        situationIdSnapshot = event.getCurrentSituation().getId();
        contextVersionSnapshot = event.contextVersion();
        generatedAt = java.time.Instant.now();
    }

    public static EventGuidance ready(ObservationEvent event, List<GuidanceCandidate> candidates) {
        if (candidates == null || candidates.isEmpty() || candidates.stream().anyMatch(candidate -> candidate == null)) {
            throw new IllegalArgumentException("READY 안내에는 대응 후보가 필요합니다.");
        }
        EventGuidance guidance = forEvent(event);
        guidance.status = GuidanceStatus.READY;
        candidates.forEach(candidate -> candidate.attachTo(guidance));
        guidance.candidates = new ArrayList<>(candidates);
        return guidance;
    }

    public static EventGuidance withheld(ObservationEvent event, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("안내 보류 사유가 필요합니다.");
        }
        EventGuidance guidance = forEvent(event);
        guidance.status = GuidanceStatus.WITHHELD;
        guidance.withheldReason = reason;
        return guidance;
    }

    private static EventGuidance forEvent(ObservationEvent event) {
        event.requireDistressConfirmation();
        EventGuidance guidance = new EventGuidance();
        guidance.event = Objects.requireNonNull(event);
        guidance.summarySnapshot = event.getSummary();
        guidance.guardianContextSnapshot = event.getGuardianContext();
        return guidance;
    }

    public boolean matchesContext(ObservationEvent event) {
        return (contextVersionSnapshot == null || (contextVersionSnapshot == event.contextVersion()
                && event.getCurrentSituation() != null && Objects.equals(situationIdSnapshot, event.getCurrentSituation().getId())))
                && Objects.equals(summarySnapshot, event.getSummary())
                && Objects.equals(guardianContextSnapshot, event.getGuardianContext());
    }
}
