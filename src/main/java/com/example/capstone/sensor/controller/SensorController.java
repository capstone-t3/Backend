package com.example.capstone.sensor.controller;

import com.example.capstone.sensor.dto.SensorBatchRequest;
import com.example.capstone.sensor.service.SensorStreamService;

import jakarta.validation.Valid;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class SensorController {

    private static final Logger log =
            LoggerFactory.getLogger(SensorController.class);

    private final SensorStreamService sensorStreamService;

    public SensorController(SensorStreamService sensorStreamService) {
        this.sensorStreamService = sensorStreamService;
    }

    @PostMapping("/sensor-batches")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SensorBatchResponse receiveSensorBatch(
            @Valid @RequestBody SensorBatchRequest request
    ) {
        // Redis에 추가한 뒤 메시지 ID 받기
        String streamId = sensorStreamService.save(request);

        log.info(
                "Redis 저장 완료: sessionId={}, sequence={}, streamId={}",
                request.getSessionId(),
                request.getSequence(),
                streamId
        );

        return new SensorBatchResponse(
                "QUEUED",
                request.getSessionId(),
                request.getSequence(),
                streamId
        );
    }

    public record SensorBatchResponse(
            String status,
            String sessionId,
            Long sequence,
            String streamId
    ) {
    }
}