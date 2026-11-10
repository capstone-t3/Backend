package com.example.capstone.recorder.core;

import com.sun.net.httpserver.HttpServer;
import org.junit.Test;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class MultipartUploadTest {
    @Test public void sendsOnlyTheEventFileAndRequiredMetadataWithoutMutatingTheFile() throws Exception {
        File wav = File.createTempFile("incident-test-", ".wav");
        try {
            try (OutputStream output = new FileOutputStream(wav)) { WavWriter.write(output, new short[]{1,2,3}, 16000); }
            byte[] original = Files.readAllBytes(wav.toPath());
            AtomicInteger calls = new AtomicInteger();
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/events/10/audio/recordings", exchange -> {
                calls.incrementAndGet();
                byte[] payload = exchange.getRequestBody().readAllBytes();
                String text = new String(payload, StandardCharsets.ISO_8859_1);
                assertEquals("POST", exchange.getRequestMethod());
                assertEquals(payload.length, Integer.parseInt(exchange.getRequestHeaders().getFirst("Content-Length")));
                assertTrue(text.contains("name=\"metadata\"")); assertTrue(text.contains("\"sessionId\":2"));
                assertTrue(text.contains("name=\"file\"; filename=\"incident.wav\"")); assertTrue(text.contains("RIFF"));
                exchange.sendResponseHeaders(202, -1); exchange.close();
            });
            server.start();
            try {
                assertEquals(202, MultipartUpload.send("http://127.0.0.1:" + server.getAddress().getPort(), 10, wav,
                        "{\"sessionId\":2,\"recordingStartedAt\":\"2026-11-10T03:02:00Z\",\"recordingEndedAt\":\"2026-11-10T03:07:00Z\"}"));
                assertEquals(1, calls.get()); assertArrayEquals(original, Files.readAllBytes(wav.toPath()));
            } finally { server.stop(0); }
        } finally { wav.delete(); }
    }
    @Test public void redirectsAreNotFollowedWithMicrophoneData() throws Exception {
        File wav = File.createTempFile("incident-test-", ".wav");
        Files.write(wav.toPath(), new byte[]{1});
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger redirected = new AtomicInteger();
        server.createContext("/events/10/audio/recordings", exchange -> {
            exchange.getRequestBody().readAllBytes(); exchange.getResponseHeaders().add("Location", "/unexpected");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/unexpected", exchange -> { redirected.incrementAndGet(); exchange.sendResponseHeaders(200, -1); exchange.close(); });
        server.start();
        try {
            assertEquals(302, MultipartUpload.send("http://127.0.0.1:" + server.getAddress().getPort(), 10, wav, "{}"));
            assertEquals(0, redirected.get());
        } finally { server.stop(0); wav.delete(); }
    }
    @Test public void backendUrlMustBeExplicitAndHttpsUnlessDebugOptIn() {
        assertEquals("https://example.org", MultipartUpload.validateBaseUrl("https://example.org/", false));
        assertThrows(IllegalArgumentException.class, () -> MultipartUpload.validateBaseUrl("http://example.org", false));
        assertThrows(IllegalArgumentException.class, () -> MultipartUpload.validateBaseUrl("https://user:secret@example.org", false));
        assertThrows(IllegalArgumentException.class, () -> MultipartUpload.validateBaseUrl("https://example.org?token=x", false));
    }
    @Test public void only202IsAcceptedAndRetriesAreBoundedWithoutMaskingPermanentErrors() {
        assertEquals(UploadDecision.SUCCESS, UploadDecision.forResponse(202, 0));
        for (int status : new int[]{200,301,400,401,403,404,409,413,415}) assertEquals(UploadDecision.FAILED, UploadDecision.forResponse(status, 0));
        for (int status : new int[]{-1,408,429,500,503,504}) {
            assertEquals(UploadDecision.RETRY, UploadDecision.forResponse(status, 3));
            assertEquals(UploadDecision.FAILED, UploadDecision.forResponse(status, 4));
        }
    }
}
