package com.example.capstone.recorder.wear;

import com.example.capstone.recorder.core.SensorReplay;
import org.json.JSONObject;
import org.json.JSONArray;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SensorReplayContractTest {
    private SensorReplay.Dataset dataset() {
        return new SensorReplay.Dataset("S2", 600000, Arrays.asList(
                new SensorReplay.Batch(0, 0, new double[64], new double[32][3], new double[4])));
    }
    private JSONObject asset() throws Exception {
        JSONObject batch = SensorBatchJson.create(dataset(), dataset().batches.get(0), 42, "watch-wesad-test", 0, Instant.EPOCH);
        for (String key : new String[]{"sessionId", "observationSessionId", "subjectId", "sentAt"}) batch.remove(key);
        return new JSONObject().put("schemaVersion", 1).put("sourceType", "WESAD_REPLAY").put("subjectId", "S2")
                .put("sourceStartOffsetMs", 600000).put("durationMs", 1000)
                .put("sampleRatesHz", new JSONObject().put("bvp", 64).put("acc", 32).put("eda", 4))
                .put("batches", new JSONArray().put(batch));
    }
    private SensorReplay.Dataset load(JSONObject asset) throws Exception {
        return ReplayDatasetLoader.load(new ByteArrayInputStream(asset.toString().getBytes(StandardCharsets.UTF_8)));
    }
    @Test public void loadsExportSchemaAndPreservesProvenance() throws Exception {
        var data = load(asset());
        assertEquals("S2", data.subjectId);
        assertEquals(600000, data.sourceStartOffsetMillis);
        assertEquals(1, data.batches.size());
    }
    @Test public void sendsRealObservationIdAndStreamIdWithSessionRelativeTime() throws Exception {
        var data = dataset();
        var json = SensorBatchJson.create(data, data.batches.get(0), 42, "watch-wesad-test", 2500, Instant.parse("2026-11-14T00:00:03Z"));
        assertEquals(42, json.getLong("observationSessionId"));
        assertEquals("watch-wesad-test", json.getString("sessionId"));
        assertEquals(2500, json.getLong("startOffsetMs")); // Not the old WESAD source offset 600000.
        assertEquals(64, json.getJSONArray("bvp").length());
        assertEquals(32, json.getJSONArray("acc").length());
        assertEquals(4, json.getJSONArray("eda").length());
        assertEquals("2026-11-14T00:00:03Z", json.getString("sentAt"));
        assertFalse(json.has("stressDetected"));
    }
    @Test public void sampleRateAndFixedSessionIdsInAssetAreRejected() throws Exception {
        var wrongRate = asset(); wrongRate.getJSONObject("sampleRatesHz").put("bvp", 25);
        assertThrows(Exception.class, () -> load(wrongRate));
        var fixedSession = asset().put("observationSessionId", 42);
        assertThrows(Exception.class, () -> load(fixedSession));
    }
    @Test public void invalidBatchOrderAndDurationAreRejected() throws Exception {
        var order = asset(); order.getJSONArray("batches").getJSONObject(0).put("sequence", 2);
        assertThrows(Exception.class, () -> load(order));
        var duration = asset().put("durationMs", 2000);
        assertThrows(Exception.class, () -> load(duration));
    }
    @Test public void wrongOrIncompleteAcknowledgementIsNotCountedAsReceived() throws Exception {
        var ack = new JSONObject().put("status", "QUEUED").put("sessionId", "watch-wesad-test").put("sequence", 0).put("streamId", "123-0");
        assertTrue(SensorBatchJson.acknowledges(ack, "watch-wesad-test", 0));
        assertFalse(SensorBatchJson.acknowledges(ack, "other-session", 0));
        assertFalse(SensorBatchJson.acknowledges(ack, "watch-wesad-test", 1));
        ack.put("sequence", "0");
        assertFalse(SensorBatchJson.acknowledges(ack, "watch-wesad-test", 0));
    }
}
