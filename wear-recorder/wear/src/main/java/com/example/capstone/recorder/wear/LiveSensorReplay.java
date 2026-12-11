package com.example.capstone.recorder.wear;

import android.os.SystemClock;
import com.example.capstone.recorder.core.*;
import org.json.JSONObject;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

/** Lives inside the prepared microphone service; never starts a background microphone itself. */
final class LiveSensorReplay implements CombinedObservation.Part {
    private final SensorReplay.Dataset dataset;
    private final SensorReplay replay;
    private final SensorBatchUpload upload = new SensorBatchUpload();
    private final SessionClock clock;
    private final long observationId, sessionStartedMillis;
    private final String backend;
    private final Consumer<String> error;
    private final String streamId = "watch-wesad-" + UUID.randomUUID();
    private volatile boolean active;
    private volatile String status = "READY", failure = "";
    private volatile int accepted;
    private volatile long startedOffsetMillis;
    private volatile String lastAcceptedAt = "";
    private Thread worker;

    LiveSensorReplay(SensorReplay.Dataset dataset, SessionClock clock, long observationId,
                    Instant sessionStarted, String backend, Consumer<String> error) {
        this.dataset = dataset; this.replay = new SensorReplay(dataset); this.clock = clock;
        this.observationId = observationId; this.sessionStartedMillis = sessionStarted.toEpochMilli();
        this.backend = backend; this.error = error;
    }
    @Override public synchronized void start() {
        if (worker != null) throw new IllegalStateException("REPLAY_ALREADY_STARTED");
        long now = SystemClock.elapsedRealtimeNanos();
        startedOffsetMillis = clock.toEpochMillis(now) - sessionStartedMillis;
        if (startedOffsetMillis < 0) throw new IllegalStateException("CLOCK_SYNC_REQUIRED");
        replay.start(now);
        active = true; status = "RUNNING";
        worker = new Thread(this::run, "watch-wesad-sender");
        worker.start();
    }
    private void run() {
        try {
            while (active) {
                SensorReplay.Batch batch = replay.poll(SystemClock.elapsedRealtimeNanos());
                if (replay.state() == SensorReplay.State.FAILED) throw new IllegalStateException("SENSOR_REPLAY_TIMING_GAP");
                if (batch != null) {
                    JSONObject body = SensorBatchJson.create(dataset, batch, observationId, streamId, startedOffsetMillis,
                            Instant.ofEpochMilli(clock.toEpochMillis(SystemClock.elapsedRealtimeNanos())));
                    if (!active) return;
                    JSONObject ack = new JSONObject(upload.send(backend, body.toString()));
                    if (!SensorBatchJson.acknowledges(ack, streamId, batch.sequence))
                        throw new IllegalStateException("SENSOR_ACK_INVALID");
                    if (!active) return;
                    accepted++; lastAcceptedAt = Instant.ofEpochMilli(clock.toEpochMillis(SystemClock.elapsedRealtimeNanos())).toString();
                    if (replay.state() == SensorReplay.State.COMPLETED) {
                        status = "COMPLETED"; active = false; return;
                    }
                }
                Thread.sleep(20);
            }
        } catch (Exception exception) {
            if (active) {
                String message = exception.getMessage();
                failure = message != null && message.matches("SENSOR_[A-Z0-9_]{1,55}") ? message : "SENSOR_TRANSMISSION_FAILED";
                status = "FAILED"; active = false;
                error.accept(failure);
            }
        }
    }
    @Override public synchronized void stop() {
        active = false;
        upload.cancel();
        if (worker != null) worker.interrupt();
        if (!status.equals("COMPLETED") && !status.equals("FAILED")) status = "STOPPED";
    }
    JSONObject state() throws Exception {
        return new JSONObject().put("sourceType", "WESAD_REPLAY").put("replayStatus", status)
                .put("sensorObservationSessionId", observationId)
                .put("replaying", active).put("sensorStreamId", streamId).put("sensorAcceptedBatches", accepted)
                .put("sensorTotalBatches", dataset.batches.size()).put("sensorFailureCode", failure)
                .put("sensorStartedOffsetMs", startedOffsetMillis)
                .put("sensorLastAcceptedAt", lastAcceptedAt.isEmpty() ? JSONObject.NULL : lastAcceptedAt);
    }
}
