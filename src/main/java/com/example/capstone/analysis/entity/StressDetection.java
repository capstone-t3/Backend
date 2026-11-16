package com.example.capstone.analysis.entity;

import com.example.capstone.analysis.dto.StressDetectionRequest;
import com.example.capstone.event.entity.ObservationEvent;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.AccessLevel;
import java.time.Instant;

@Entity
@Table(name = "stress_detections", uniqueConstraints = @UniqueConstraint(name = "uk_stress_result", columnNames = "result_id"))
@Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StressDetection {
    public enum CaptureStatus { PENDING, CAPTURED, CAPTURED_PARTIAL, FAILED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "result_id", nullable = false, updatable = false) private String resultId;
    @OneToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(nullable = false, unique = true) private ObservationEvent event;
    @Column(nullable = false, updatable = false) private String sensorSessionId;
    @Column(nullable = false, updatable = false) private String subjectId;
    @Column(nullable = false, updatable = false) private Long detectedOffsetMs;
    @Enumerated(EnumType.STRING) @Column(nullable = false, updatable = false) private StressDetectionRequest.Origin origin;
    @Column(nullable = false, updatable = false) private String modelName;
    @Column(nullable = false, updatable = false) private Instant receivedAt;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private CaptureStatus captureStatus;
    private String failureCode;
    private Instant acknowledgedAt;

    public static StressDetection received(StressDetectionRequest request, ObservationEvent event, Instant now) {
        StressDetection result = new StressDetection();
        result.resultId = request.resultId(); result.event = event;
        result.sensorSessionId = request.sensorSessionId(); result.subjectId = request.subjectId();
        result.detectedOffsetMs = request.detectedOffsetMs(); result.origin = request.origin();
        result.modelName = request.modelName(); result.receivedAt = now; result.captureStatus = CaptureStatus.PENDING;
        return result;
    }
    public boolean matches(StressDetectionRequest request) {
        return event.getSession().getId().equals(request.observationSessionId())
                && sensorSessionId.equals(request.sensorSessionId()) && subjectId.equals(request.subjectId())
                && detectedOffsetMs.equals(request.detectedOffsetMs()) && origin == request.origin() && modelName.equals(request.modelName());
    }
    public void acknowledge(CaptureStatus status, String code, Instant now) {
        captureStatus = status; failureCode = code; acknowledgedAt = now;
    }
}
