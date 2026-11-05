package com.example.capstone.session.service;

import com.example.capstone.child.entity.Child;
import com.example.capstone.child.repository.ChildRepository;
import com.example.capstone.session.dto.response.*;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import com.example.capstone.session.repository.ObservationSessionRepository;
import com.example.capstone.session.telemetry.service.SessionTelemetryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ObservationSessionService {

    private final ChildRepository childRepository;
    private final ObservationSessionRepository observationSessionRepository;
    private final SessionTelemetryService sessionTelemetryService;

    @Transactional(readOnly = true)
    public SessionStatusResponse getSession(Long sessionId) {
        ObservationSession session = observationSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 관찰 세션이 존재하지 않습니다."
                ));

        // TODO: 인증과 아동-보호자 관계 구현 후, DTO 변환 전에 조회 권한을 검증한다.
        return SessionStatusResponse.from(session, sessionTelemetryService.getSignalReception(sessionId), sessionTelemetryService.getAnalysis(sessionId));
    }

    @Transactional
    public SessionStartResponse startSession(Long childId) {

        Child child = childRepository.findById(childId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 아동이 존재하지 않습니다."
                ));

        ObservationSession session = ObservationSession.start(child);

        ObservationSession savedSession =
                observationSessionRepository.save(session);

        return SessionStartResponse.from(savedSession);
    }

    @Transactional
    public SessionEndResponse endSession(Long childId, Long sessionId) {

        ObservationSession session = observationSessionRepository
                .findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 관찰 세션이 존재하지 않습니다."
                ));

        if (!session.getChild().getId().equals(childId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "해당 아동의 관찰 세션이 아닙니다."
            );
        }

        if (session.getStatus() == SessionStatus.CANCELLED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "취소된 관찰 세션은 종료할 수 없습니다."
            );
        }

        session.end();

        return SessionEndResponse.from(session);
    }

}
