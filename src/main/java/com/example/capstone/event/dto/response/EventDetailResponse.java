package com.example.capstone.event.dto.response;

import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.InitialConfirmation;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.ai.dto.AiRecordResponse;
import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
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
    private final InitialConfirmation initialConfirmation;
    private final Instant initiallyConfirmedAt;
    private final AiRecordResponse incidentAudio;
    private final AiRecordResponse situation;
    private final AiRecordResponse aiProcessing;
    private final GuidanceResponse guidance;

    public static EventDetailResponse from(ObservationEvent event) {
        return from(event, null);
    }

    public static EventDetailResponse from(ObservationEvent event, GuidanceResponse guidance) {
        return new EventDetailResponse(
                event.getId(),
                event.getSession().getId(),
                event.getSession().getChild().getId(),
                event.getDetectedAt(),
                event.getStatus(),
                event.getSummary(),
                event.getActualResponse(),
                event.getOutcome(),
                event.getGuardianContext(),
                event.getInitialConfirmation(),
                event.getInitiallyConfirmedAt(),
                AiRecordResponse.from(event.getIncidentInput(), event.contextVersion()),
                AiRecordResponse.from(event.getCurrentSituation(), event.contextVersion()),
                AiRecordResponse.from(event.getLatestAiAttempt(), event.contextVersion()),
                guidance
        );
    }
}
