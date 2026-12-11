package com.example.capstone.event.guidance.entity;

import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.entity.EventStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.AccessLevel;
import java.time.Instant;

@Entity
@Table(name = "guidance_generations", indexes = @Index(name = "idx_guidance_generation_event", columnList = "event_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidanceGeneration {
    public enum Status { PROCESSING, COMPLETED, FAILED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "event_id", nullable = false)
    private ObservationEvent event;
    @Enumerated(EnumType.STRING) private Status status;
    @Enumerated(EnumType.STRING) private EventStatus previousEventStatus;
    @Column(columnDefinition = "LONGTEXT", nullable = false) private String inputJson;
    @Column(columnDefinition = "LONGTEXT") private String resultJson;
    @Column(columnDefinition = "LONGTEXT") private String previousGuidanceJson;
    private String failureCode;
    private Instant createdAt;
    private Instant completedAt;

    public static GuidanceGeneration start(ObservationEvent event, String input, String previousGuidance) {
        GuidanceGeneration run = new GuidanceGeneration();
        run.event = event;
        run.previousEventStatus = event.getStatus();
        run.inputJson = input;
        run.previousGuidanceJson = previousGuidance;
        run.status = Status.PROCESSING;
        run.createdAt = Instant.now();
        return run;
    }
    public void complete(String result) { resultJson = result; status = Status.COMPLETED; completedAt = Instant.now(); }
    public void fail(String code) { failureCode = code; status = Status.FAILED; completedAt = Instant.now(); }
    public void recordRejectedResult(String result) { resultJson = result; }
}
