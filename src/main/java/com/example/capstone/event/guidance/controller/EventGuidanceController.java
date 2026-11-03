package com.example.capstone.event.guidance.controller;

import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
import com.example.capstone.event.guidance.service.EventGuidanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/events/{eventId}/guidance")
@RequiredArgsConstructor
public class EventGuidanceController {

    private final EventGuidanceService eventGuidanceService;

    @GetMapping
    public ResponseEntity<GuidanceResponse> getGuidance(@PathVariable("eventId") Long eventId) {
        return ResponseEntity.ok(eventGuidanceService.getGuidance(eventId));
    }
}
