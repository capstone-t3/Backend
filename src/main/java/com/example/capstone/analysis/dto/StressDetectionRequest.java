package com.example.capstone.analysis.dto;

import jakarta.validation.constraints.*;

public record StressDetectionRequest(
        @NotBlank @Size(max = 255) String resultId,
        @NotNull @Positive Long observationSessionId,
        @NotBlank @Size(max = 255) String sensorSessionId,
        @NotBlank @Size(max = 255) String subjectId,
        @NotNull @PositiveOrZero Long detectedOffsetMs,
        @NotNull Origin origin,
        @NotBlank @Size(max = 255) String modelName) {
    public enum Origin { MODEL, SIMULATION }
}
