package com.example.capstone.event.feedback.controller;

import com.example.capstone.event.feedback.dto.FeedbackResponse;
import com.example.capstone.event.feedback.dto.FeedbackTextRequest;
import com.example.capstone.event.feedback.service.EventFeedbackService;
import com.example.capstone.event.feedback.service.FeedbackStore;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;

@RestController
@RequestMapping("/events/{eventId}/feedback")
@RequiredArgsConstructor
public class EventFeedbackController {

    private final EventFeedbackService feedbackService;
    private final FeedbackStore feedbackStore;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FeedbackResponse> submitText(
            @PathVariable("eventId") Long eventId, @Valid @RequestBody FeedbackTextRequest request
    ) {
        return created(eventId, feedbackService.submitText(eventId, request.getText()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FeedbackResponse> submitAudio(
            @PathVariable("eventId") Long eventId, @RequestPart("file") MultipartFile file
    ) {
        return created(eventId, feedbackService.submitAudio(eventId, file));
    }

    @GetMapping
    public ResponseEntity<FeedbackResponse> getLatest(@PathVariable("eventId") Long eventId) {
        return ResponseEntity.ok(feedbackStore.getLatest(eventId));
    }

    private ResponseEntity<FeedbackResponse> created(Long eventId, FeedbackResponse response) {
        return ResponseEntity.created(URI.create("/events/" + eventId + "/feedback")).body(response);
    }
}
