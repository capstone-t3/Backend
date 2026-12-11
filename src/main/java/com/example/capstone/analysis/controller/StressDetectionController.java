package com.example.capstone.analysis.controller;

import com.example.capstone.analysis.dto.*;
import com.example.capstone.analysis.entity.StressDetection;
import com.example.capstone.analysis.service.StressDetectionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;

@RestController @RequiredArgsConstructor
public class StressDetectionController {
    private final StressDetectionService service;
    @PostMapping("/api/v1/stress-detections")
    public ResponseEntity<CaptureRequestResponse> receive(@Valid @RequestBody StressDetectionRequest request) {
        try { return ResponseEntity.accepted().body(service.receive(request)); }
        catch (DataIntegrityViolationException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "감지 결과 ID가 이미 등록되어 있습니다.");
        }
    }
    @GetMapping("/sessions/{sessionId}/capture-requests")
    public List<CaptureRequestResponse> pending(@PathVariable Long sessionId) { return service.pending(sessionId); }
    public record CaptureAck(@NotNull StressDetection.CaptureStatus status, @Size(max = 64) String failureCode) { }
    @PostMapping("/sessions/{sessionId}/capture-requests/{requestId}/ack")
    public CaptureRequestResponse acknowledge(@PathVariable Long sessionId, @PathVariable Long requestId,
                                             @Valid @RequestBody CaptureAck request) {
        return service.acknowledge(sessionId, requestId, request.status(), request.failureCode());
    }
}
