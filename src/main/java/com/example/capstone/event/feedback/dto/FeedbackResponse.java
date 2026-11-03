package com.example.capstone.event.feedback.dto;

import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.feedback.entity.EventFeedback;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class FeedbackResponse {

    private final Long feedbackId;
    private final Long eventId;
    private final FeedbackInputType inputType;
    private final String transcript;
    private final String actualResponse;
    private final EventOutcome outcome;
    private final String responseEvidence;
    private final String outcomeEvidence;
    private final Instant createdAt;

    public static FeedbackResponse from(EventFeedback feedback) {
        return new FeedbackResponse(feedback.getId(), feedback.getEvent().getId(), feedback.getInputType(),
                feedback.getTranscript(), feedback.getActualResponse(), feedback.getOutcome(),
                feedback.getResponseEvidence(), feedback.getOutcomeEvidence(), feedback.getCreatedAt());
    }
}
