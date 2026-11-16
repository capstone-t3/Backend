package com.example.capstone.recorder.core;

/** Starts recording before replay; every failed start rolls both participants back. */
public final class CombinedObservation {
    public interface Part { void start() throws Exception; void stop(); }
    private final Part recording, replay;
    private boolean started, stopped;
    public CombinedObservation(Part recording, Part replay) { this.recording = recording; this.replay = replay; }
    public synchronized void start() throws Exception {
        if (started || stopped) throw new IllegalStateException("OBSERVATION_ALREADY_STARTED");
        try {
            recording.start();
            replay.start();
            started = true;
        } catch (Exception failure) {
            try { stop(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    public synchronized void stop() {
        if (stopped) return;
        stopped = true;
        try { replay.stop(); } finally { recording.stop(); }
    }
}
