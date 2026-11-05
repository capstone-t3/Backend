package com.example.capstone.session.telemetry.entity;

import com.example.capstone.analysis.dto.AnalysisResultRequest;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.Instant;

@Entity
@Table(name = "dummy_analysis_receipts", indexes = @Index(name = "idx_dummy_session_time", columnList = "observation_session_id, received_at"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DummyAnalysisReceipt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "observation_session_id")
    private ObservationSession observationSession;

    @Column(nullable = false, unique = true)
    private String resultId;
    @Column(nullable = false)
    private String sourceSessionId;
    @Column(nullable = false)
    private String subjectId;
    @Column(nullable = false)
    private String state;
    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    public static DummyAnalysisReceipt received(AnalysisResultRequest request, ObservationSession session, Instant now) {
        DummyAnalysisReceipt receipt = new DummyAnalysisReceipt();
        receipt.observationSession = session;
        receipt.resultId = request.getResultId();
        receipt.sourceSessionId = request.getSessionId();
        receipt.subjectId = request.getSubjectId();
        receipt.state = request.getState();
        receipt.receivedAt = now;
        return receipt;
    }
}
