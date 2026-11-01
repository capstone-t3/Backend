package com.example.capstone.session.dto.response;

import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class SessionStartResponse {

    private final Long sessionId;
    private final Long childId;
    private final Instant startedAt;
    private final SessionStatus status;

    public static SessionStartResponse from(ObservationSession session) {
        return new SessionStartResponse(
                session.getId(),
                session.getChild().getId(),
                session.getStartedAt(),
                session.getStatus()
        );
    }
}