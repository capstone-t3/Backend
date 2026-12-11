package com.example.capstone.event.controller;

import com.example.capstone.event.dto.response.EventListResponse;
import com.example.capstone.event.service.ChildEventService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/children/{childId}/events")
@RequiredArgsConstructor
public class ChildEventController {

    private final ChildEventService childEventService;

    @GetMapping
    public ResponseEntity<List<EventListResponse>> getEvents(@PathVariable("childId") Long childId) {
        return ResponseEntity.ok(childEventService.getEvents(childId));
    }
}
