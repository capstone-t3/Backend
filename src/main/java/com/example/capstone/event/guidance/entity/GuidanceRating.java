package com.example.capstone.event.guidance.entity;

import com.example.capstone.event.entity.ObservationEvent;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "guidance_ratings", uniqueConstraints = @UniqueConstraint(
        name = "uk_guidance_rating_event_candidate", columnNames = {"event_id", "candidate_id"}))
public class GuidanceRating {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private ObservationEvent event;

    // Candidate IDs can disappear when guidance is regenerated, so retain a snapshot.
    @Column(name = "candidate_id", nullable = false)
    private Long candidateId;
    @Column(nullable = false, length = 500)
    private String title;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;
    @Column(columnDefinition = "TEXT")
    private String applicableWhen;
    @Column(columnDefinition = "TEXT")
    private String situation;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Outcome outcome;

    public GuidanceRating(ObservationEvent event, GuidanceCandidate candidate, Outcome outcome) {
        this.event = event;
        candidateId = candidate.getId();
        title = candidate.getTitle();
        description = candidate.getDescription();
        applicableWhen = candidate.getApplicableWhen();
        var current = event.getCurrentSituation();
        situation = current == null ? event.getSummary() : current.getDetail();
        this.outcome = outcome;
    }

    public void revise(Outcome outcome) { this.outcome = outcome; }

    public enum Outcome {
        HELPED(1), DID_NOT_HELP(-1);

        private final int score;
        Outcome(int score) { this.score = score; }
        public int score() { return score; }
    }
}
