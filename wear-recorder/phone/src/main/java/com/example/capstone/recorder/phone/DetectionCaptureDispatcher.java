package com.example.capstone.recorder.phone;

import org.json.JSONObject;
import java.time.Instant;

/** Persist the watch ACK before reporting it, so a lost server response never requires a new event. */
public final class DetectionCaptureDispatcher {
    public interface Capture { JSONObject capture(long sessionId, long eventId, Instant detectedAt) throws Exception; }
    public interface Report { void acknowledge(long sessionId, long requestId, JSONObject result) throws Exception; }
    public interface Store {
        String get(String key);
        void put(String key, String value);
    }
    private final Capture capture;
    private final Report report;
    private final Store store;
    public DetectionCaptureDispatcher(Capture capture, Report report, Store store) {
        this.capture = capture; this.report = report; this.store = store;
    }
    public String dispatch(long sessionId, JSONObject request) throws Exception {
        long eventId = request.getLong("eventId"), id = request.getLong("requestId");
        Instant detectedAt = Instant.parse(request.getString("detectedAt"));
        if (sessionId <= 0 || eventId <= 0 || id <= 0 || request.getLong("sessionId") != sessionId
                || !"PENDING".equals(request.getString("captureStatus"))) throw new IllegalArgumentException("INVALID_CAPTURE_REQUEST");
        String key = "capture-" + sessionId + "-" + id;
        String saved = store.get(key);
        JSONObject ack;
        if (saved != null && !saved.isEmpty()) ack = new JSONObject(saved);
        else {
            String previous = store.get(key + "-attempts");
            int attempts = previous == null ? 0 : Integer.parseInt(previous);
            if (attempts >= 3) ack = new JSONObject().put("status", "FAILED").put("failureCode", "WATCH_CAPTURE_UNCONFIRMED");
            else {
                store.put(key + "-attempts", Integer.toString(attempts + 1));
                JSONObject reply = capture.capture(sessionId, eventId, detectedAt);
                String status = reply.optString("status");
                if (!("CAPTURED".equals(status) || "CAPTURED_PARTIAL".equals(status))
                        || reply.optLong("sessionId") != sessionId || reply.optLong("eventId") != eventId
                        || !detectedAt.equals(Instant.parse(reply.getString("detectedAt"))))
                    throw new IllegalStateException("WATCH_CAPTURE_UNCONFIRMED");
                ack = new JSONObject().put("status", status);
            }
            store.put(key, ack.toString());
        }
        report.acknowledge(sessionId, id, ack);
        return ack.getString("status");
    }
}
