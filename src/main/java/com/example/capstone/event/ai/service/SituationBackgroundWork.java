package com.example.capstone.event.ai.service;

import com.example.capstone.event.guidance.service.WarmGuidanceClient;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
class SituationBackgroundWork {
    private final SituationService situations;
    private final EventAiStore store;
    private final IncidentHighlightSelector highlights;
    private final WarmGuidanceClient guidance;
    private final ObjectMapper mapper;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(3, 3, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(24));

    record RecordingReady(Long eventId) {}
    record DraftReady(Long eventId, Long situationId, String title, String detail, String guardianContext,
                      boolean refreshHighlight) {}

    @EventListener
    void recordingReady(RecordingReady event) {
        submit("automatic_draft", event.eventId(), () -> situations.proposeFromRecording(event.eventId()));
    }

    @EventListener
    void draftReady(DraftReady event) {
        if (event.refreshHighlight()) {
            submit("highlight_refresh", event.eventId(), () -> {
                var revision = store.highlightRevision(event.eventId());
                if (revision.situationId().equals(event.situationId())) {
                    store.refreshHighlight(revision, highlights.select(revision.recording(), revision.situation()));
                }
            });
        }
        if (guidance.isEnabled()) {
            submit("guidance_prefetch", event.eventId(), () -> guidance.prefetch(mapper.createObjectNode()
                    .put("title", event.title()).put("detail", event.detail()).put("guardianContext", event.guardianContext())));
        }
    }

    private void submit(String stage, Long eventId, Runnable action) {
        try {
            executor.execute(() -> {
                long start = System.nanoTime();
                try {
                    action.run();
                } catch (RuntimeException failure) {
                    log.warn("Background event AI failed. stage={} eventId={} code={}", stage, eventId,
                            AiProcessingException.codeOf(failure));
                } finally {
                    log.info("Background event AI. stage={} eventId={} durationMs={}", stage, eventId,
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            });
        } catch (RejectedExecutionException failure) {
            log.warn("Background event AI queue unavailable. stage={} eventId={}", stage, eventId);
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
