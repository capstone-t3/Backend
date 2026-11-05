package com.example.capstone.session.dto.response;

import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import com.example.capstone.session.telemetry.dto.SignalReceptionResponse;
import com.example.capstone.session.telemetry.dto.AnalysisStatusResponse;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class SessionStatusResponse {

    private final Long sessionId;
    private final Long childId;
    private final Instant startedAt;
    private final Instant endedAt;
    private final SessionStatus status;
    private final SignalReceptionResponse signalReception;
    private final AnalysisStatusResponse analysis;

    public static SessionStatusResponse from(ObservationSession session, SignalReceptionResponse reception, AnalysisStatusResponse analysis) {
        return new SessionStatusResponse(
                session.getId(),
                session.getChild().getId(),
                session.getStartedAt(),
                session.getEndedAt(),
                session.getStatus(),
                reception,
                analysis
        );
    }
}
