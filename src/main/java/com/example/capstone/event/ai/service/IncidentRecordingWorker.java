package com.example.capstone.event.ai.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.incident-processing.enabled", havingValue = "true", matchIfMissing = true)
public class IncidentRecordingWorker {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(IncidentRecordingWorker.class);
    private final EventAiStore store;
    private final SituationService situations;

    @Scheduled(fixedDelayString = "${app.incident-processing.poll-delay-ms:5000}")
    public void processNext() {
        for (Long id : store.queuedRecordings()) {
            try {
                if (situations.processQueuedRecording(id)) return;
            } catch (RuntimeException exception) {
                // The stage runner persists failures; never log source audio, transcript or API credentials.
                LOG.warn("Stored incident audio processing failed: recordId={}, type={}", id, exception.getClass().getSimpleName());
                return;
            }
        }
    }
}
