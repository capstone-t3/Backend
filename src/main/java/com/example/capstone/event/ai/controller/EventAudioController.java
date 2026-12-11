package com.example.capstone.event.ai.controller;

import com.example.capstone.event.ai.service.SituationService;
import com.example.capstone.event.ai.dto.AiRecordResponse;
import com.example.capstone.event.dto.response.EventDetailResponse;
import com.example.capstone.event.service.ObservationEventService;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import jakarta.validation.Valid;
import com.example.capstone.event.ai.dto.IncidentRecordingRequest;
import java.net.URI;

@RestController
@RequestMapping("/events/{eventId}/audio")
@RequiredArgsConstructor
public class EventAudioController {
    private final SituationService situations;
    private final ObservationEventService events;

    @PostMapping(value = "/recordings", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<EventDetailResponse> store(@PathVariable("eventId") Long eventId,
            @RequestPart("file") MultipartFile file, @Valid @RequestPart("metadata") IncidentRecordingRequest metadata) {
        situations.storeIncidentRecording(eventId, file, metadata);
        return ResponseEntity.accepted().location(URI.create("/events/" + eventId + "/audio")).body(events.getEvent(eventId));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<EventDetailResponse> upload(@PathVariable("eventId") Long eventId,
            @RequestPart("file") MultipartFile file, @RequestParam("clipStartOffsetMs") @PositiveOrZero Long offset) {
        situations.uploadIncident(eventId, file, offset);
        return ResponseEntity.created(URI.create("/events/" + eventId)).body(events.getEvent(eventId));
    }

    @GetMapping
    public ResponseEntity<AiRecordResponse> get(@PathVariable("eventId") Long eventId) {
        var response = events.getEvent(eventId);
        if (response.getIncidentAudio() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "사건 녹음이 없습니다.");
        return ResponseEntity.ok(response.getIncidentAudio());
    }

    @PostMapping("/retry")
    public ResponseEntity<EventDetailResponse> retry(@PathVariable("eventId") Long eventId) {
        situations.retryIncident(eventId);
        return ResponseEntity.ok(events.getEvent(eventId));
    }

    @PostMapping("/situation")
    public ResponseEntity<EventDetailResponse> proposeFromRecording(@PathVariable("eventId") Long eventId) {
        situations.proposeFromRecording(eventId);
        return ResponseEntity.ok(events.getEvent(eventId));
    }

    @PostMapping("/highlight/refresh")
    public ResponseEntity<AiRecordResponse> refreshHighlight(@PathVariable("eventId") Long eventId) {
        situations.refreshHighlight(eventId);
        return get(eventId);
    }

    @GetMapping("/environment")
    public tools.jackson.databind.JsonNode environment(@PathVariable("eventId") Long eventId) {
        var incident = events.getEvent(eventId).getIncidentAudio();
        if (incident == null || incident.getEnvironmentalAudio() == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "저장된 환경음 분석이 없습니다.");
        return incident.getEnvironmentalAudio();
    }

    @PostMapping("/environment/retry")
    public ResponseEntity<EventDetailResponse> retryEnvironment(@PathVariable("eventId") Long eventId) {
        situations.retryEnvironment(eventId);
        return ResponseEntity.ok(events.getEvent(eventId));
    }
}
