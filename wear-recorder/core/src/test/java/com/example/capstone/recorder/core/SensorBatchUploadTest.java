package com.example.capstone.recorder.core;

import com.sun.net.httpserver.HttpServer;
import org.junit.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class SensorBatchUploadTest {
    @Test public void postsJsonToExistingEndpointAndAcceptsOnly202() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/api/v1/sensor-batches", exchange -> {
            requests.incrementAndGet();
            assertEquals("POST", exchange.getRequestMethod());
            assertEquals("{\"sequence\":0}", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"status\":\"QUEUED\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, response.length);
            exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            String response = new SensorBatchUpload().send("http://127.0.0.1:" + server.getAddress().getPort(), "{\"sequence\":0}");
            assertTrue(response.contains("QUEUED"));
            assertEquals(1, requests.get());
        } finally { server.stop(0); }
    }
    @Test public void nonAcceptedResponseIsFailureAndNotRetried() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/api/v1/sensor-batches", exchange -> {
            calls.incrementAndGet(); exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "/must-not-follow");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.start();
        try {
            IOException error = assertThrows(IOException.class, () -> new SensorBatchUpload().send(
                    "http://127.0.0.1:" + server.getAddress().getPort(), "{}"));
            assertEquals("SENSOR_HTTP_302", error.getMessage());
            assertEquals(1, calls.get());
        } finally { server.stop(0); }
    }
    @Test public void cancelledSenderCannotSendAnotherBatch() {
        var sender = new SensorBatchUpload(); sender.cancel();
        assertThrows(IOException.class, () -> sender.send("http://127.0.0.1:1", "{}"));
    }
}
