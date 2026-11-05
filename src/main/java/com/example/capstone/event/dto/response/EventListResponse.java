package com.example.capstone.event.dto.response;

import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.ObservationEvent;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class EventListResponse {

    private final Long eventId;
    private final Instant detectedAt;
    private final EventStatus status;
    private final String summary;
    private final EventOutcome outcome;

    public static EventListResponse from(ObservationEvent event) {
        return new EventListResponse(event.getId(), event.getDetectedAt(), event.getStatus(),
                event.getSummary(), event.getOutcome());
    }
}
