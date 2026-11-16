package com.example.capstone.analysis.dto;

import com.example.capstone.analysis.entity.StressDetection;
import java.time.Instant;

public record CaptureRequestResponse(Long requestId, String resultId, Long sessionId, Long eventId,
        Instant detectedAt, StressDetectionRequest.Origin origin, String modelName,
        StressDetection.CaptureStatus captureStatus, String failureCode) {
    public static CaptureRequestResponse from(StressDetection result) {
        return new CaptureRequestResponse(result.getId(), result.getResultId(), result.getEvent().getSession().getId(),
                result.getEvent().getId(), result.getEvent().getDetectedAt(), result.getOrigin(), result.getModelName(),
                result.getCaptureStatus(), result.getFailureCode());
    }
}
