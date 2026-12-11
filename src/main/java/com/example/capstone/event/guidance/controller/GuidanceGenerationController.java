package com.example.capstone.event.guidance.controller;

import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
import com.example.capstone.event.guidance.entity.GuidanceRating;
import com.example.capstone.event.guidance.entity.GuidanceStatus;
import com.example.capstone.event.guidance.service.GuidanceGenerationService;
import com.example.capstone.event.guidance.service.GuidanceGenerationStore;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/events/{eventId}/guidance")
@RequiredArgsConstructor
public class GuidanceGenerationController {
    private final GuidanceGenerationService service;
    private final GuidanceGenerationStore store;

    @PostMapping
    public ResponseEntity<GuidanceResponse> generate(@PathVariable("eventId") Long eventId,
            @RequestParam(name = "regenerate", defaultValue = "false") boolean regenerate) {
        var result = service.generate(eventId, regenerate);
        return result.getStatus() == GuidanceStatus.PENDING ? ResponseEntity.ok(result)
                : ResponseEntity.created(URI.create("/events/" + eventId + "/guidance")).body(result);
    }
    @GetMapping("/generation")
    public GuidanceGenerationStore.GenerationResponse generation(@PathVariable("eventId") Long eventId) {
        return store.latest(eventId);
    }

    @PutMapping("/candidates/{candidateId}/rating")
    public GuidanceGenerationStore.RatingResponse rate(@PathVariable("eventId") Long eventId,
            @PathVariable("candidateId") Long candidateId, @Valid @RequestBody RatingRequest request) {
        return store.rate(eventId, candidateId, request.outcome());
    }

    public record RatingRequest(@NotNull GuidanceRating.Outcome outcome) {}
}
