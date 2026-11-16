package com.example.capstone.recorder.wear;

import com.example.capstone.recorder.core.SensorReplay;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.time.Instant;

final class SensorBatchJson {
    private SensorBatchJson() { }
    static JSONObject create(SensorReplay.Dataset dataset, SensorReplay.Batch batch, long observationId,
                             String streamId, long startedOffsetMillis, Instant sentAt) throws JSONException {
        if (observationId <= 0 || startedOffsetMillis < 0 || streamId == null || streamId.isEmpty())
            throw new IllegalArgumentException("INVALID_SENSOR_BINDING");
        JSONArray acc = new JSONArray(), bvp = new JSONArray(), eda = new JSONArray();
        for (double[] row : batch.acc()) acc.put(new JSONObject().put("x", row[0]).put("y", row[1]).put("z", row[2]));
        for (double value : batch.bvp()) bvp.put(value);
        for (double value : batch.eda()) eda.put(value);
        return new JSONObject().put("subjectId", dataset.subjectId).put("sessionId", streamId)
                .put("observationSessionId", observationId).put("sequence", batch.sequence)
                .put("startOffsetMs", Math.addExact(startedOffsetMillis, batch.startOffsetMillis)).put("durationMs", 1000)
                .put("sentAt", sentAt.toString()).put("bvp", bvp).put("acc", acc).put("eda", eda);
    }
    static boolean acknowledges(JSONObject ack, String streamId, int sequence) {
        Object value = ack.opt("sequence");
        return "QUEUED".equals(ack.opt("status")) && streamId.equals(ack.opt("sessionId"))
                && (value instanceof Integer || value instanceof Long) && ((Number) value).longValue() == sequence
                && ack.opt("streamId") instanceof String && !ack.optString("streamId").isEmpty();
    }
}
