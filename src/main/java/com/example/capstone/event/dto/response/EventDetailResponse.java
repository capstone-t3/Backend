package com.example.capstone.event.dto.response;

import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.ObservationEvent;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class EventDetailResponse {

    private final Long eventId;
    private final Long sessionId;
    private final Long childId;
    private final Instant detectedAt;
    private final EventStatus status;
    private final String summary;
    private final String actualResponse;
    private final EventOutcome outcome;
    private final String guardianContext;

    public static EventDetailResponse from(ObservationEvent event) {
        return new EventDetailResponse(
                event.getId(),
                event.getSession().getId(),
                event.getSession().getChild().getId(),
                event.getDetectedAt(),
                event.getStatus(),
                event.getSummary(),
                event.getActualResponse(),
                event.getOutcome(),
                event.getGuardianContext()
        );
    }
}
