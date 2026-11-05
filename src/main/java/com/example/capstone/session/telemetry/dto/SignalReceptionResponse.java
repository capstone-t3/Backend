package com.example.capstone.session.telemetry.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import java.time.Instant;

@Getter
@AllArgsConstructor
public class SignalReceptionResponse {
    public enum Status { UNKNOWN, RECEIVING, STALE }

    private final Status status;
    private final Instant lastReceivedAt;
    private final String sourceSessionId;
    private final String subjectId;
    private final long timeoutSeconds;

    public static SignalReceptionResponse unknown(long timeoutSeconds) {
        return new SignalReceptionResponse(Status.UNKNOWN, null, null, null, timeoutSeconds);
    }
}
