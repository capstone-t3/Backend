package com.example.capstone.child.controller;

import com.example.capstone.child.dto.request.ChildCreateRequest;
import com.example.capstone.child.dto.request.ChildUpdateRequest;
import com.example.capstone.child.dto.response.ChildCreateResponse;
import com.example.capstone.child.dto.response.ChildProfileResponse;
import com.example.capstone.child.service.ChildService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@RequestMapping("/children")
@RequiredArgsConstructor
public class ChildController {
    private final ChildService childService;

    @PostMapping
    public ResponseEntity<ChildCreateResponse> createChild(
            @Valid @RequestBody ChildCreateRequest request){
        ChildCreateResponse response = childService.createChild(request);
        return ResponseEntity.created(URI.create("/children"+response.getId())).body(response);
    }

    @GetMapping("/{childId}")
    public ResponseEntity<ChildProfileResponse> getChildProfile(
            @PathVariable("childId") Long childId
    ) {
        return ResponseEntity.ok(
                childService.getChildProfile(childId)
        );
    }

    @PatchMapping("/{childId}")
    public ResponseEntity<ChildProfileResponse> updateChildProfile(
            @PathVariable("childId") Long childId,
            @Valid @RequestBody ChildUpdateRequest request
    ) {
        return ResponseEntity.ok(
                childService.updateChildProfile(childId, request)
        );
    }
}

