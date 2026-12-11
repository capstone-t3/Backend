package com.example.capstone.event.ai.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;

public record IncidentRecordingRequest(@NotNull @Positive Long sessionId,
                                       @NotNull Instant recordingStartedAt,
                                       @NotNull Instant recordingEndedAt) { }
