package com.example.capstone.analysis.service;

import com.example.capstone.analysis.dto.*;
import com.example.capstone.analysis.entity.StressDetection;
import com.example.capstone.analysis.repository.StressDetectionRepository;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.repository.ObservationEventRepository;
import com.example.capstone.session.entity.SessionStatus;
import com.example.capstone.session.repository.ObservationSessionRepository;
import com.example.capstone.session.telemetry.repository.SensorBatchReceiptRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.*;
import java.util.*;

@Service
public class StressDetectionService {
    private final ObservationSessionRepository sessions;
    private final ObservationEventRepository events;
    private final StressDetectionRepository detections;
    private final SensorBatchReceiptRepository batches;
    private final Clock clock;
    private final boolean simulationEnabled;
    public StressDetectionService(ObservationSessionRepository sessions, ObservationEventRepository events,
            StressDetectionRepository detections, SensorBatchReceiptRepository batches, Clock clock,
            @Value("${app.detection.simulation-enabled:false}") boolean simulationEnabled) {
        this.sessions = sessions; this.events = events; this.detections = detections; this.batches = batches;
        this.clock = clock; this.simulationEnabled = simulationEnabled;
    }
    @Transactional
    public CaptureRequestResponse receive(StressDetectionRequest request) {
        var session = sessions.findByIdForUpdate(request.observationSessionId())
                .orElseThrow(() -> error(404, "관찰 세션이 존재하지 않습니다."));
        var previous = detections.findByResultId(request.resultId());
        if (previous.isPresent()) {
            if (!previous.get().matches(request)) throw error(409, "같은 결과 ID에 다른 감지 정보가 등록되어 있습니다.");
            return CaptureRequestResponse.from(previous.get());
        }
        if (request.origin() == StressDetectionRequest.Origin.SIMULATION && !simulationEnabled)
            throw error(409, "시연용 감지 결과 등록이 비활성화되어 있습니다.");
        if (session.getStatus() != SessionStatus.OBSERVING) throw error(409, "종료된 세션에는 새 감지 결과를 등록할 수 없습니다.");
        Instant detected;
        try { detected = session.getStartedAt().plusMillis(request.detectedOffsetMs()); }
        catch (DateTimeException | ArithmeticException exception) { throw error(400, "감지 시각 범위를 확인해주세요."); }
        if (detected.isAfter(Instant.now(clock))) throw error(400, "미래 감지 시각은 등록할 수 없습니다.");
        if (!batches.coversDetection(session.getId(), request.sensorSessionId(), request.subjectId(), request.detectedOffsetMs()))
            throw error(409, "해당 세션·재생 스트림·시각에 연결된 센서 수신 기록이 없습니다.");
        var event = events.save(ObservationEvent.detect(session, detected));
        var result = detections.saveAndFlush(StressDetection.received(request, event, Instant.now(clock)));
        return CaptureRequestResponse.from(result);
    }
    @Transactional(readOnly = true)
    public List<CaptureRequestResponse> pending(Long sessionId) {
        if (!sessions.existsById(sessionId)) throw error(404, "관찰 세션이 존재하지 않습니다.");
        return detections.findByEvent_Session_IdAndCaptureStatusOrderByIdAsc(sessionId,
                StressDetection.CaptureStatus.PENDING, PageRequest.of(0, 50)).stream().map(CaptureRequestResponse::from).toList();
    }
    @Transactional
    public CaptureRequestResponse acknowledge(Long sessionId, Long requestId, StressDetection.CaptureStatus status, String failureCode) {
        var result = detections.findLockedById(requestId).orElseThrow(() -> error(404, "녹음 확보 요청이 존재하지 않습니다."));
        if (!result.getEvent().getSession().getId().equals(sessionId)) throw error(404, "해당 세션의 요청이 아닙니다.");
        if (status == null || status == StressDetection.CaptureStatus.PENDING
                || (status == StressDetection.CaptureStatus.FAILED ? failureCode == null || !failureCode.matches("[A-Z0-9_]{1,64}") : failureCode != null))
            throw error(400, "녹음 확보 결과를 확인해주세요.");
        if (result.getCaptureStatus() != StressDetection.CaptureStatus.PENDING) {
            if (result.getCaptureStatus() != status || !Objects.equals(result.getFailureCode(), failureCode))
                throw error(409, "이미 다른 녹음 확보 결과가 저장되어 있습니다.");
        } else result.acknowledge(status, failureCode, Instant.now(clock));
        return CaptureRequestResponse.from(result);
    }
    private static ResponseStatusException error(int status, String message) {
        return new ResponseStatusException(HttpStatus.valueOf(status), message);
    }
}
