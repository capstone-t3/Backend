package com.example.capstone.analysis.controller;

import com.example.capstone.analysis.dto.AnalysisResultRequest;
import com.example.capstone.notification.FcmNotificationService;
import com.example.capstone.session.telemetry.service.TelemetryRecorder;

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
public class AnalysisController {

    private static final Logger log = LoggerFactory.getLogger(AnalysisController.class);

    private final FcmNotificationService notificationService;
    private final TelemetryRecorder telemetryRecorder;

    public AnalysisController(FcmNotificationService notificationService, TelemetryRecorder telemetryRecorder) {
        this.notificationService = notificationService;
        this.telemetryRecorder = telemetryRecorder;
    }

    @PostMapping("/analysis-results")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void receiveAnalysisResult(@Valid @RequestBody AnalysisResultRequest request) {
        telemetryRecorder.checkSession(request.getObservationSessionId());
        log.info(
                "DUMMY analysis received (connection test only): resultId={}, sessionId={}, "
                        + "subjectId={}, startOffsetMs={}, endOffsetMs={}, state={}, isDummy={}",
                request.getResultId(), request.getSessionId(), request.getSubjectId(),
                request.getStartOffsetMs(), request.getEndOffsetMs(),
                request.getState(), request.getIsDummy()
        );
        notificationService.sendDummyResult(request);
        telemetryRecorder.recordDummyResult(request);
    }
}
