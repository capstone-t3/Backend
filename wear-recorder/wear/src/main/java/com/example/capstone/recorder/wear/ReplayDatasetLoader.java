package com.example.capstone.recorder.wear;

import com.example.capstone.recorder.core.SensorReplay;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

final class ReplayDatasetLoader {
    private ReplayDatasetLoader() { }
    static SensorReplay.Dataset load(InputStream input) throws IOException, JSONException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (data.size() + count > 8 * 1024 * 1024) throw new IOException("REPLAY_FILE_TOO_LARGE");
            data.write(buffer, 0, count);
        }
        JSONObject root = new JSONObject(data.toString(StandardCharsets.UTF_8.name()));
        if (integer(root, "schemaVersion") != 1 || !"WESAD_REPLAY".equals(root.get("sourceType"))
                || root.has("sessionId") || root.has("observationSessionId") || root.has("sentAt"))
            throw new JSONException("INVALID_REPLAY_HEADER");
        JSONObject rates = root.getJSONObject("sampleRatesHz");
        if (integer(rates, "bvp") != 64 || integer(rates, "acc") != 32 || integer(rates, "eda") != 4)
            throw new JSONException("UNSUPPORTED_SAMPLE_RATES");
        JSONArray rows = root.getJSONArray("batches");
        if (rows.length() < 1 || rows.length() > 3600 || integer(root, "durationMs") != rows.length() * 1000L)
            throw new JSONException("INVALID_REPLAY_DURATION");
        var batches = new ArrayList<SensorReplay.Batch>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (integer(row, "durationMs") != 1000) throw new JSONException("INVALID_BATCH_DURATION");
            JSONArray axes = row.getJSONArray("acc");
            if (axes.length() != 32) throw new JSONException("INVALID_ACC_COUNT");
            double[][] acc = new double[32][3];
            for (int index = 0; index < 32; index++) {
                JSONObject axis = axes.getJSONObject(index);
                acc[index] = new double[]{number(axis.get("x")), number(axis.get("y")), number(axis.get("z"))};
            }
            long sequence = integer(row, "sequence");
            if (sequence != i) throw new JSONException("NON_CONTIGUOUS_BATCHES");
            batches.add(new SensorReplay.Batch(i, integer(row, "startOffsetMs"),
                    vector(row.getJSONArray("bvp"), 64), acc, vector(row.getJSONArray("eda"), 4)));
        }
        Object subject = root.get("subjectId");
        if (!(subject instanceof String)) throw new JSONException("INVALID_SUBJECT_ID");
        return new SensorReplay.Dataset((String) subject, integer(root, "sourceStartOffsetMs"), batches);
    }
    private static long integer(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Integer) && !(value instanceof Long)) throw new JSONException("EXPECTED_INTEGER");
        return ((Number) value).longValue();
    }
    private static double number(Object value) throws JSONException {
        if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue()))
            throw new JSONException("EXPECTED_FINITE_NUMBER");
        return ((Number) value).doubleValue();
    }
    private static double[] vector(JSONArray array, int size) throws JSONException {
        if (array.length() != size) throw new JSONException("INVALID_SAMPLE_COUNT");
        double[] values = new double[size];
        for (int i = 0; i < size; i++) values[i] = number(array.get(i));
        return values;
    }
}
