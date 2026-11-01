package com.example.capstone.sensor.dto;

public record SensorBatchResponse(
        String status,
        String sessionId,
        Long sequence,
        String streamId
) {
}