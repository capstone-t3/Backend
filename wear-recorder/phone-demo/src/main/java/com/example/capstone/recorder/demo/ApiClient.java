package com.example.capstone.recorder.demo;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

final class ApiClient {
    static JSONObject request(String base, String method, String path, JSONObject body) throws Exception {
        return new JSONObject(requestText(base, method, path, body, false));
    }
    static org.json.JSONArray list(String base, String path) throws Exception {
        return new org.json.JSONArray(requestText(base, "GET", path, null, true));
    }
    private static String requestText(String base, String method, String path, JSONObject body, boolean array) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            connection.setInstanceFollowRedirects(false); connection.setRequestMethod(method);
            connection.setConnectTimeout(10000); connection.setReadTimeout(15000);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true); connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("서버 요청 실패: HTTP " + status);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096]; int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > 262144) throw new IOException("서버 응답 크기 초과");
                    output.write(buffer, 0, count);
                }
                return output.size() == 0 ? (array ? "[]" : "{}") : output.toString("UTF-8");
            }
        } finally { connection.disconnect(); }
    }
}
