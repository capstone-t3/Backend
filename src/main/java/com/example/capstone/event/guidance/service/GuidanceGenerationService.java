package com.example.capstone.event.guidance.service;

import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class GuidanceGenerationService {
    private final GuidanceGenerationStore store;
    private final GuidanceGenerator generator;

    public GuidanceResponse generate(Long eventId) {
        return generate(eventId, false);
    }

    public GuidanceResponse generate(Long eventId, boolean regenerate) {
        var pending = store.pendingObservationSupport(eventId);
        if (pending.isPresent()) return pending.get();
        var job = store.begin(eventId, regenerate);
        tools.jackson.databind.JsonNode result = null;
        try {
            result = generator.generate(eventId, job.input());
            return store.complete(job.id(), result);
        }
        catch (RuntimeException exception) {
            store.fail(job.id(), exception instanceof ResponseStatusException status ? "HTTP_" + status.getStatusCode().value() : "PROCESSING_FAILED", result);
            throw exception;
        }
    }
}
