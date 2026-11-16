package com.example.capstone.recorder.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** One bounded request at a time, no redirects or automatic retry of a live sensor batch. */
public final class SensorBatchUpload {
    private volatile boolean cancelled;
    private HttpURLConnection active;
    public String send(String baseUrl, String json) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + "/api/v1/sensor-batches").openConnection();
        synchronized (this) {
            if (cancelled || active != null) { connection.disconnect(); throw new IOException("SENSOR_UPLOAD_STOPPED"); }
            active = connection;
        }
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(1500);
            connection.setReadTimeout(1500);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            if (cancelled) throw new IOException("SENSOR_UPLOAD_STOPPED");
            try (OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            int code = connection.getResponseCode();
            if (code != 202) throw new IOException("SENSOR_HTTP_" + code);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024]; int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > 16384) throw new IOException("SENSOR_ACK_TOO_LARGE");
                    output.write(buffer, 0, count);
                }
                if (cancelled) throw new IOException("SENSOR_UPLOAD_STOPPED");
                return output.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            synchronized (this) { if (active == connection) active = null; }
            connection.disconnect();
        }
    }
    public synchronized void cancel() {
        cancelled = true;
        if (active != null) active.disconnect();
    }
}
