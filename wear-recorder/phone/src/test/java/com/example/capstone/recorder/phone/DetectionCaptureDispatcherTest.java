package com.example.capstone.recorder.phone;

import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class DetectionCaptureDispatcherTest {
    private JSONObject request() throws Exception {
        return new JSONObject().put("requestId", 7).put("sessionId", 2).put("eventId", 10)
                .put("detectedAt", "2026-11-14T01:00:00Z").put("captureStatus", "PENDING");
    }
    private DetectionCaptureDispatcher.Store store() {
        var values = new HashMap<String, String>();
        return new DetectionCaptureDispatcher.Store() {
            public String get(String key) { return values.get(key); }
            public void put(String key, String value) { values.put(key, value); }
        };
    }
    private JSONObject captured(long session, long event, java.time.Instant time) throws Exception {
        return new JSONObject().put("status", "CAPTURED_PARTIAL").put("sessionId", session).put("eventId", event).put("detectedAt", time.toString());
    }
    @Test public void dispatchesOriginalEventIdAndDetectionTimeThenAcknowledges() throws Exception {
        var calls = new AtomicInteger();
        var dispatcher = new DetectionCaptureDispatcher((session,event,time) -> {
            assertEquals(2, session); assertEquals(10, event); assertEquals("2026-11-14T01:00:00Z", time.toString());
            return captured(session,event,time);
        }, (session,id,result) -> { assertEquals(7,id); assertEquals("CAPTURED_PARTIAL",result.getString("status")); calls.incrementAndGet(); }, store());
        assertEquals("CAPTURED_PARTIAL", dispatcher.dispatch(2, request()));
        assertEquals(1, calls.get());
    }
    @Test public void lostServerAckReusesPersistedWatchAckWithoutRecapture() throws Exception {
        var captures = new AtomicInteger(); var reports = new AtomicInteger();
        var dispatcher = new DetectionCaptureDispatcher((session,event,time) -> { captures.incrementAndGet(); return captured(session,event,time); },
                (session,id,result) -> { if (reports.incrementAndGet() == 1) throw new IOException("lost response"); }, store());
        assertThrows(IOException.class, () -> dispatcher.dispatch(2, request()));
        dispatcher.dispatch(2, request());
        assertEquals(1, captures.get()); assertEquals(2,reports.get());
    }
    @Test public void differentSessionNeverReceivesCapture() throws Exception {
        var count = new AtomicInteger();
        var dispatcher = new DetectionCaptureDispatcher((s,e,t) -> { count.incrementAndGet(); return captured(s,e,t); }, (s,i,r) -> {}, store());
        assertThrows(IllegalArgumentException.class, () -> dispatcher.dispatch(3, request()));
        assertEquals(0,count.get());
    }
    @Test public void repeatedUnconfirmedCaptureIsBoundedAndNotCalledAgain() throws Exception {
        var count = new AtomicInteger();
        var dispatcher = new DetectionCaptureDispatcher((s,e,t) -> { count.incrementAndGet(); throw new IOException("watch unavailable"); },
                (s,i,r) -> assertEquals("WATCH_CAPTURE_UNCONFIRMED",r.getString("failureCode")), store());
        for (int i=0;i<3;i++) assertThrows(IOException.class, () -> dispatcher.dispatch(2,request()));
        assertEquals("FAILED",dispatcher.dispatch(2,request()));
        assertEquals(3,count.get());
    }
}
