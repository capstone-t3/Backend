package com.example.capstone.session.telemetry.service;

import com.example.capstone.session.telemetry.dto.AnalysisStatusResponse;
import com.example.capstone.session.telemetry.dto.SignalReceptionResponse;
import com.example.capstone.session.telemetry.repository.DummyAnalysisReceiptRepository;
import com.example.capstone.session.telemetry.repository.SensorBatchReceiptRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Instant;

@Service
public class SessionTelemetryService {
    private final SensorBatchReceiptRepository batches;
    private final DummyAnalysisReceiptRepository dummyResults;
    private final Clock clock;
    private final long timeoutSeconds;

    public SessionTelemetryService(SensorBatchReceiptRepository batches, DummyAnalysisReceiptRepository dummyResults,
                                   Clock clock, @Value("${app.observation.signal-timeout-seconds:15}") long timeoutSeconds) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("Signal timeout must be positive");
        }
        this.batches = batches;
        this.dummyResults = dummyResults;
        this.clock = clock;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Transactional(readOnly = true)
    public SignalReceptionResponse getSignalReception(Long sessionId) {
        return batches.findFirstByObservationSession_IdOrderByReceivedAtDescIdDesc(sessionId).map(receipt -> {
            Instant now = Instant.now(clock);
            SignalReceptionResponse.Status status = receipt.getReceivedAt().isAfter(now)
                    ? SignalReceptionResponse.Status.UNKNOWN
                    : receipt.getReceivedAt().isBefore(now.minusSeconds(timeoutSeconds))
                    ? SignalReceptionResponse.Status.STALE : SignalReceptionResponse.Status.RECEIVING;
            return new SignalReceptionResponse(status, receipt.getReceivedAt(), receipt.getSourceSessionId(), receipt.getSubjectId(), timeoutSeconds);
        }).orElseGet(() -> SignalReceptionResponse.unknown(timeoutSeconds));
    }

    @Transactional(readOnly = true)
    public AnalysisStatusResponse getAnalysis(Long sessionId) {
        // Redis 수집 대기열은 실제 분석 작업의 실행 근거가 아니다. 실제 분석 파이프라인은 아직 없다.
        return dummyResults.findFirstByObservationSession_IdOrderByReceivedAtDescIdDesc(sessionId)
                .map(AnalysisStatusResponse::withDummy).orElseGet(AnalysisStatusResponse::unknown);
    }
}
