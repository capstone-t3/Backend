package com.example.capstone.event.controller;

import com.example.capstone.event.dto.response.EventDetailResponse;
import com.example.capstone.event.dto.request.EventCreateRequest;
import com.example.capstone.event.dto.request.EventContextUpdateRequest;
import com.example.capstone.event.dto.request.EventConfirmationRequest;
import com.example.capstone.event.ai.dto.SituationConfirmationRequest;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import com.example.capstone.event.dto.response.EventListResponse;
import com.example.capstone.event.service.ObservationEventService;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.net.URI;

@RestController
@RequiredArgsConstructor
public class ObservationEventController {

    private final ObservationEventService observationEventService;

    @PostMapping("/events/{eventId}/confirmation")
    public ResponseEntity<EventDetailResponse> confirmInitially(
            @PathVariable("eventId") Long eventId, @Valid @RequestBody EventConfirmationRequest request
    ) {
        return ResponseEntity.ok(observationEventService.confirmInitially(eventId, request));
    }

    @PatchMapping(value = "/events/{eventId}/context", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EventDetailResponse> updateContext(
            @PathVariable("eventId") Long eventId,
            @Valid @RequestBody EventContextUpdateRequest request
    ) {
        return ResponseEntity.ok(observationEventService.updateContext(eventId, request));
    }

    @PatchMapping(value = "/events/{eventId}/context", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<EventDetailResponse> updateContextAudio(@PathVariable("eventId") Long eventId,
                                                                 @RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(observationEventService.updateContextAudio(eventId, file));
    }

    @PostMapping("/events/{eventId}/context/confirmation")
    public ResponseEntity<EventDetailResponse> confirmSituation(@PathVariable("eventId") Long eventId,
                                                               @Valid @RequestBody SituationConfirmationRequest request) {
        return ResponseEntity.ok(observationEventService.confirmSituation(eventId, request));
    }

    @PostMapping("/sessions/{sessionId}/events")
    public ResponseEntity<EventDetailResponse> createEvent(
            @PathVariable("sessionId") Long sessionId,
            @Valid @RequestBody EventCreateRequest request
    ) {
        EventDetailResponse response = observationEventService.createEvent(sessionId, request);
        return ResponseEntity.created(URI.create("/events/" + response.getEventId())).body(response);
    }

    @GetMapping("/sessions/{sessionId}/events")
    public ResponseEntity<List<EventListResponse>> getEvents(
            @PathVariable("sessionId") Long sessionId
    ) {
        return ResponseEntity.ok(observationEventService.getEvents(sessionId));
    }

    @GetMapping("/events/{eventId}")
    public ResponseEntity<EventDetailResponse> getEvent(
            @PathVariable("eventId") Long eventId
    ) {
        return ResponseEntity.ok(observationEventService.getEvent(eventId));
    }
}
