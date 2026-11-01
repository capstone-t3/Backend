package com.example.capstone.session.controller;

import com.example.capstone.session.dto.response.SessionEndResponse;
import com.example.capstone.session.dto.response.SessionStartResponse;
import com.example.capstone.session.service.ObservationSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/children/{childId}/sessions")
@RequiredArgsConstructor
public class ObservationSessionController {

    private final ObservationSessionService observationSessionService;

    @PostMapping
    public ResponseEntity<SessionStartResponse> startSession(
            @PathVariable("childId") Long childId
    ) {
        SessionStartResponse response =
                observationSessionService.startSession(childId);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @PatchMapping("/{sessionId}/end")
    public ResponseEntity<SessionEndResponse> endSession(
            @PathVariable("childId") Long childId,@PathVariable("sessionId") Long sessionId
    ) {
        SessionEndResponse response =
                observationSessionService.endSession(childId,sessionId);

        return ResponseEntity.ok(response);
    }
}