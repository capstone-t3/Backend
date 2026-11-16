package com.example.capstone.session.telemetry.entity;

import com.example.capstone.sensor.dto.SensorBatchRequest;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.Instant;

@Entity
@Table(name = "sensor_batch_receipts", indexes = @Index(name = "idx_receipt_session_time", columnList = "observation_session_id, received_at"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SensorBatchReceipt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "observation_session_id")
    private ObservationSession observationSession;

    @Column(nullable = false)
    private String sourceSessionId;
    @Column(nullable = false)
    private String subjectId;
    @Column(name = "batch_sequence", nullable = false)
    private Long sequence;
    @Column(nullable = false)
    private String streamId;
    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;
    private Long startOffsetMs;
    private Integer durationMs;

    public static SensorBatchReceipt accepted(SensorBatchRequest request, ObservationSession session, String streamId, Instant now) {
        SensorBatchReceipt receipt = new SensorBatchReceipt();
        receipt.observationSession = session;
        receipt.sourceSessionId = request.getSessionId();
        receipt.subjectId = request.getSubjectId();
        receipt.sequence = request.getSequence();
        receipt.streamId = streamId;
        receipt.receivedAt = now;
        receipt.startOffsetMs = request.getStartOffsetMs();
        receipt.durationMs = request.getDurationMs();
        return receipt;
    }
}
