package com.example.capstone.recorder.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class MultipartUpload {
    private MultipartUpload() { }
    public static String validateBaseUrl(String input, boolean allowHttp) {
        URI uri = URI.create(input);
        if (!("https".equals(uri.getScheme()) || allowHttp && "http".equals(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("INVALID_BACKEND_URL");
        String result = input; while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
        return result;
    }
    public static int send(String baseUrl, long eventId, File wav, String metadata) throws IOException {
        if (eventId <= 0 || !wav.isFile() || wav.length() == 0 || wav.length() >= 25_000_000) throw new IllegalArgumentException("INVALID_RECORDING");
        String boundary = "capstone-" + UUID.randomUUID();
        byte[] first = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"metadata\"\r\nContent-Type: application/json\r\n\r\n"
                + metadata + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"incident.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] last = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + "/events/" + eventId + "/audio/recordings").openConnection();
        try {
            connection.setInstanceFollowRedirects(false); connection.setRequestMethod("POST"); connection.setDoOutput(true);
            connection.setConnectTimeout(15000); connection.setReadTimeout(30000);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            connection.setFixedLengthStreamingMode(first.length + wav.length() + last.length);
            try (OutputStream output = connection.getOutputStream(); InputStream input = new FileInputStream(wav)) {
                output.write(first); byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                output.write(last);
            }
            return connection.getResponseCode();
        } finally { connection.disconnect(); }
    }
}
