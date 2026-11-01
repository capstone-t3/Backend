package com.example.capstone.session.controller;

import com.example.capstone.session.dto.response.SessionStatusResponse;
import com.example.capstone.session.service.ObservationSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/sessions")
@RequiredArgsConstructor
public class SessionStatusController {

    private final ObservationSessionService observationSessionService;

    @GetMapping("/{sessionId}")
    public ResponseEntity<SessionStatusResponse> getSession(
            @PathVariable("sessionId") Long sessionId
    ) {
        return ResponseEntity.ok(observationSessionService.getSession(sessionId));
    }
}
