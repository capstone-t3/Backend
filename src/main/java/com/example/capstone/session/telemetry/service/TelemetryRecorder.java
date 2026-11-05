package com.example.capstone.session.telemetry.service;

import com.example.capstone.analysis.dto.AnalysisResultRequest;
import com.example.capstone.sensor.dto.SensorBatchRequest;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.repository.ObservationSessionRepository;
import com.example.capstone.session.telemetry.entity.DummyAnalysisReceipt;
import com.example.capstone.session.telemetry.entity.SensorBatchReceipt;
import com.example.capstone.session.telemetry.repository.DummyAnalysisReceiptRepository;
import com.example.capstone.session.telemetry.repository.SensorBatchReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class TelemetryRecorder {
    private final ObservationSessionRepository sessions;
    private final SensorBatchReceiptRepository batches;
    private final DummyAnalysisReceiptRepository dummyResults;
    private final Clock clock;

    @Transactional(readOnly = true)
    public void checkSession(Long sessionId) {
        linkedSession(sessionId);
        // TODO: 인증 도입 후 명시한 관찰 세션의 데이터 등록 권한을 검증한다.
    }

    @Transactional
    public void recordAcceptedBatch(SensorBatchRequest request, String streamId) {
        batches.save(SensorBatchReceipt.accepted(request, linkedSession(request.getObservationSessionId()), streamId, Instant.now(clock)));
    }

    @Transactional
    public void recordDummyResult(AnalysisResultRequest request) {
        if (!Boolean.TRUE.equals(request.getIsDummy()) || !"DUMMY_TEST".equals(request.getState())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "현재 더미 분석 결과만 지원합니다.");
        }
        if (!dummyResults.existsByResultId(request.getResultId())) {
            dummyResults.save(DummyAnalysisReceipt.received(request, linkedSession(request.getObservationSessionId()), Instant.now(clock)));
        }
    }

    private ObservationSession linkedSession(Long sessionId) {
        // 재생기의 문자열 sessionId를 DB ID로 파싱하거나 추정하지 않는다.
        return sessionId == null ? null : sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "연결할 관찰 세션이 존재하지 않습니다."));
    }
}
