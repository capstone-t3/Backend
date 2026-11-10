package com.example.capstone.event.guidance.controller;

import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
import com.example.capstone.event.guidance.service.GuidanceGenerationService;
import com.example.capstone.event.guidance.service.GuidanceGenerationStore;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;

@RestController
@RequestMapping("/events/{eventId}/guidance")
@RequiredArgsConstructor
public class GuidanceGenerationController {
    private final GuidanceGenerationService service;
    private final GuidanceGenerationStore store;

    @PostMapping
    public ResponseEntity<GuidanceResponse> generate(@PathVariable("eventId") Long eventId,
            @RequestParam(name = "regenerate", defaultValue = "false") boolean regenerate) {
        return ResponseEntity.created(URI.create("/events/" + eventId + "/guidance")).body(service.generate(eventId, regenerate));
    }
    @GetMapping("/generation")
    public GuidanceGenerationStore.GenerationResponse generation(@PathVariable("eventId") Long eventId) {
        return store.latest(eventId);
    }
}
