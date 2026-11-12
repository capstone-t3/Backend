package com.example.capstone.recorder.wear;

import android.content.Context;
import android.util.AtomicFile;
import com.example.capstone.recorder.core.PcmRingBuffer;
import com.example.capstone.recorder.core.SessionClock;
import com.example.capstone.recorder.core.WavWriter;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

final class Outbox {
    private final File directory;
    Outbox(Context context) { directory = new File(context.getFilesDir(), "incident-outbox"); }
    private File file(long session, long event, String suffix) {
        if (session <= 0 || event <= 0) throw new IllegalArgumentException("Invalid IDs");
        return new File(directory, "s" + session + "-e" + event + suffix);
    }
    synchronized JSONObject existing(long session, long event) throws Exception {
        File path = file(session, event, ".json");
        if (!path.isFile()) return null;
        return new JSONObject(new String(new AtomicFile(path).readFully(), StandardCharsets.UTF_8));
    }
    synchronized JSONObject save(long session, long event, Instant detectedAt, String backendUrl, String ownerNode,
            PcmRingBuffer.Clip clip, SessionClock clock, String timestampSource) throws Exception {
        JSONObject previous = existing(session, event);
        if (previous != null) {
            if (!detectedAt.toString().equals(previous.getString("detectedAt"))) throw new IllegalStateException("EVENT_TIME_MISMATCH");
            return previous;
        }
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("OUTBOX_UNAVAILABLE");
        File[] pending = directory.listFiles((dir, name) -> name.endsWith(".wav"));
        if (pending != null && pending.length >= 8) throw new IllegalStateException("OUTBOX_FULL");
        if (directory.getUsableSpace() < clip.samples.length * 2L + 1_048_576L) throw new IllegalStateException("OUTBOX_FULL");
        File wav = file(session, event, ".wav");
        File temporary = file(session, event, ".tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary)) {
                WavWriter.write(stream, clip.samples, AudioEngine.RATE); stream.getFD().sync();
            }
            if (!temporary.renameTo(wav)) throw new IOException("OUTBOX_WRITE_FAILED");
            JSONObject entry = new JSONObject().put("sessionId", session).put("eventId", event)
                    .put("detectedAt", detectedAt.toString()).put("backendUrl", backendUrl).put("ownerNode", ownerNode)
                    .put("recordingStartedAt", Instant.ofEpochMilli(clock.toEpochMillis(clip.startedNanos)).toString())
                    .put("recordingEndedAt", Instant.ofEpochMilli(clock.toEpochMillis(clip.endedNanos)).toString())
                    .put("missingBeforeMillis", clip.missingBeforeMillis).put("missingAfterMillis", clip.missingAfterMillis)
                    .put("clockUncertaintyMillis", clock.uncertaintyMillis).put("timestampSource", timestampSource)
                    .put("discontinuities", clip.discontinuities).put("state", "PENDING");
            write(session, event, entry);
            return entry;
        } catch (Exception error) { temporary.delete(); wav.delete(); throw error; }
    }
    synchronized void write(long session, long event, JSONObject entry) throws Exception {
        AtomicFile atomic = new AtomicFile(file(session, event, ".json"));
        FileOutputStream stream = null;
        try { stream = atomic.startWrite(); stream.write(entry.toString().getBytes(StandardCharsets.UTF_8)); atomic.finishWrite(stream); }
        catch (Exception failure) { if (stream != null) atomic.failWrite(stream); throw failure; }
    }
    File audio(long session, long event) { return file(session, event, ".wav"); }
    synchronized int pendingCount() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".wav")); return files == null ? 0 : files.length;
    }
    synchronized void retryAll(Context context) {
        enqueueStored(context, true);
    }
    synchronized void resumePending(Context context) {
        enqueueStored(context, false);
    }
    private void enqueueStored(Context context, boolean retryFailed) {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return;
        for (File file : files) {
            try {
                JSONObject entry = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
                long session = entry.getLong("sessionId"), event = entry.getLong("eventId");
                if (audio(session, event).isFile() && (retryFailed || "PENDING".equals(entry.optString("state"))))
                    UploadWorker.enqueue(context, session, event);
            } catch (Exception ignored) { /* Keep unreadable entries; never upload fabricated metadata. */ }
        }
    }
}
