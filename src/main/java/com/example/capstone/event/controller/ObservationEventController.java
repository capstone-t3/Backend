package com.example.capstone.event.controller;

import com.example.capstone.event.dto.response.EventDetailResponse;
import com.example.capstone.event.dto.request.EventCreateRequest;
import com.example.capstone.event.dto.request.EventContextUpdateRequest;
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

    @PatchMapping("/events/{eventId}/context")
    public ResponseEntity<EventDetailResponse> updateContext(
            @PathVariable("eventId") Long eventId,
            @Valid @RequestBody EventContextUpdateRequest request
    ) {
        return ResponseEntity.ok(observationEventService.updateContext(eventId, request));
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
