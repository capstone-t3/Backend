package com.example.capstone.event.feedback.service;

import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.feedback.entity.FeedbackInputType;

import java.nio.file.Path;

public interface FeedbackExtractor {

    Result extractText(Long eventId, String text);

    Result extractAudio(Long eventId, Path audio);

    record Result(String transcript, String actualResponse, EventOutcome outcome,
                  String responseEvidence, String outcomeEvidence, String model, FeedbackInputType inputType) {
        public Result {
            if (transcript == null || transcript.isBlank() || transcript.length() > 5000
                    || outcome == null || model == null || model.isBlank() || model.length() > 100 || inputType == null) {
                throw new IllegalArgumentException("Invalid feedback extraction result");
            }
            if (actualResponse != null && (actualResponse.isBlank() || actualResponse.length() > 5000
                    || responseEvidence == null || responseEvidence.isBlank() || !transcript.contains(responseEvidence))) {
                throw new IllegalArgumentException("Actual response must have evidence in the transcript");
            }
            if (actualResponse == null && responseEvidence != null) {
                throw new IllegalArgumentException("Response evidence without an action");
            }
            if (outcome == EventOutcome.UNKNOWN && outcomeEvidence != null) {
                throw new IllegalArgumentException("UNKNOWN must not claim outcome evidence");
            }
            if (outcome != EventOutcome.UNKNOWN && (outcomeEvidence == null || outcomeEvidence.isBlank()
                    || !transcript.contains(outcomeEvidence))) {
                throw new IllegalArgumentException("Reported outcome must have evidence in the transcript");
            }
        }
    }
}
