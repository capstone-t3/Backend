package com.example.capstone.analysis;

import com.example.capstone.analysis.controller.StressDetectionController;
import com.example.capstone.analysis.dto.*;
import com.example.capstone.analysis.entity.StressDetection;
import com.example.capstone.analysis.service.StressDetectionService;
import com.example.capstone.child.entity.Child;
import com.example.capstone.event.repository.ObservationEventRepository;
import com.example.capstone.sensor.dto.SensorBatchRequest;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.telemetry.entity.SensorBatchReceipt;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.concurrent.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest(properties = "app.detection.simulation-enabled=true")
@Import({StressDetectionService.class, StressDetectionTests.TimeConfig.class})
class StressDetectionTests {
    @TestConfiguration static class TimeConfig { @Bean Clock clock() { return Clock.systemUTC(); } }
    @Autowired EntityManager em;
    @Autowired StressDetectionService service;
    @Autowired ObservationEventRepository events;
    private MockMvc mvc;
    private final JsonMapper json = JsonMapper.builder().build();
    @BeforeEach void setup() { mvc = MockMvcBuilders.standaloneSetup(new StressDetectionController(service)).build(); }
    ObservationSession session() {
        var child = Child.builder().nickname("test").build(); em.persist(child);
        var session = ObservationSession.start(child);
        ReflectionTestUtils.setField(session, "startedAt", Instant.now().minusSeconds(60)); em.persist(session);
        SensorBatchRequest batch = new SensorBatchRequest();
        batch.setSessionId("watch-wesad-test"); batch.setSubjectId("S2"); batch.setSequence(4L);
        batch.setStartOffsetMs(4000L); batch.setDurationMs(1000);
        em.persist(SensorBatchReceipt.accepted(batch, session, "redis-4", Instant.now())); em.flush();
        return session;
    }
    StressDetectionRequest request(ObservationSession session) {
        return new StressDetectionRequest("result-" + session.getId(), session.getId(), "watch-wesad-test", "S2", 5000L,
                StressDetectionRequest.Origin.SIMULATION, "connection-test-not-a-model");
    }
    @Test void createsOneEventAndPendingCaptureWithoutConfirmingStress() throws Exception {
        var session = session(); var request = request(session);
        mvc.perform(post("/api/v1/stress-detections").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.origin").value("SIMULATION"))
                .andExpect(jsonPath("$.captureStatus").value("PENDING"));
        var event = events.findBySession_IdOrderByDetectedAtDescIdDesc(session.getId()).get(0);
        assertEquals(session.getStartedAt().plusMillis(5000), event.getDetectedAt());
        assertNull(event.getInitialConfirmation()); assertNull(event.getOutcome()); assertNull(event.getIncidentInput());
        assertEquals("DETECTED", event.getStatus().name());
        mvc.perform(get("/sessions/{id}/capture-requests", session.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].eventId").value(event.getId()));
    }
    @Test void repeatedResultsReturnSameEventAndChangedPayloadConflicts() {
        var session = session(); var request = request(session);
        var first = service.receive(request); var second = service.receive(request);
        assertEquals(first.eventId(), second.eventId()); assertEquals(first.requestId(), second.requestId());
        var changed = new StressDetectionRequest(request.resultId(), session.getId(), request.sensorSessionId(), "other", 5000L, request.origin(), request.modelName());
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.receive(changed)).getStatusCode().value());
        assertEquals(1, events.findBySession_IdOrderByDetectedAtDescIdDesc(session.getId()).size());
    }
    @Test void differentStreamAndUnreceivedTimeAreRejected() {
        var session = session();
        for (var request : new StressDetectionRequest[]{
                new StressDetectionRequest("wrong-stream", session.getId(), "other", "S2", 5000L, StressDetectionRequest.Origin.MODEL, "fixture"),
                new StressDetectionRequest("wrong-time", session.getId(), "watch-wesad-test", "S2", 9000L, StressDetectionRequest.Origin.MODEL, "fixture")})
            assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.receive(request)).getStatusCode().value());
        assertTrue(events.findBySession_IdOrderByDetectedAtDescIdDesc(session.getId()).isEmpty());
    }
    @Test void missingSessionAndClosedSessionAreRejected() throws Exception {
        mvc.perform(post("/api/v1/stress-detections").contentType(MediaType.APPLICATION_JSON).content(
                "{\"resultId\":\"missing\",\"observationSessionId\":999999,\"sensorSessionId\":\"x\",\"subjectId\":\"S2\",\"detectedOffsetMs\":1,\"origin\":\"MODEL\",\"modelName\":\"fixture\"}"))
                .andExpect(status().isNotFound());
        var session = session(); session.end(); em.flush();
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.receive(request(session))).getStatusCode().value());
    }
    @Test void ackIsIdempotentAndCannotCrossSessionsOrDowngrade() {
        var session = session(); var result = service.receive(request(session)); var other = session();
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> service.acknowledge(other.getId(), result.requestId(), StressDetection.CaptureStatus.CAPTURED, null)).getStatusCode().value());
        service.acknowledge(session.getId(), result.requestId(), StressDetection.CaptureStatus.CAPTURED_PARTIAL, null);
        service.acknowledge(session.getId(), result.requestId(), StressDetection.CaptureStatus.CAPTURED_PARTIAL, null);
        assertTrue(service.pending(session.getId()).isEmpty());
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.acknowledge(session.getId(), result.requestId(), StressDetection.CaptureStatus.FAILED, "ERROR")).getStatusCode().value());
    }
    @Test void simulationRequiresExplicitEnablement() {
        var session = session();
        ReflectionTestUtils.setField(service, "simulationEnabled", false);
        try { assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.receive(request(session))).getStatusCode().value()); }
        finally { ReflectionTestUtils.setField(service, "simulationEnabled", true); }
    }
    @Test void negativeOffsetAndInvalidOriginAre400() throws Exception {
        var request = json.writeValueAsString(request(session()));
        for (String body : new String[]{request.replace("5000", "-1"), request.replace("SIMULATION", "DUMMY_TEST")})
            mvc.perform(post("/api/v1/stress-detections").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
    }
    @Test void futureDetectionAndMissingCaptureSessionAreRejected() throws Exception {
        var session = session();
        var future = new StressDetectionRequest("future", session.getId(), "watch-wesad-test", "S2", 120000L,
                StressDetectionRequest.Origin.MODEL, "fixture");
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> service.receive(future)).getStatusCode().value());
        mvc.perform(get("/sessions/999999/capture-requests")).andExpect(status().isNotFound());
    }
    @Test void invalidCaptureAckDoesNotRemovePendingRequest() {
        var session = session(); var result = service.receive(request(session));
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> service.acknowledge(session.getId(), result.requestId(),
                StressDetection.CaptureStatus.FAILED, "private text is not a code")).getStatusCode().value());
        assertEquals(1, service.pending(session.getId()).size());
    }
    @Test void concurrentSameResultCreatesExactlyOneEvent() throws Exception {
        var session = session(); var request = request(session);
        TestTransaction.flagForCommit(); TestTransaction.end();
        var executor = Executors.newFixedThreadPool(2); var start = new CountDownLatch(1);
        try {
            Callable<CaptureRequestResponse> call = () -> { start.await(); return service.receive(request); };
            var first = executor.submit(call); var second = executor.submit(call); start.countDown();
            assertEquals(first.get(10, TimeUnit.SECONDS).eventId(), second.get(10, TimeUnit.SECONDS).eventId());
        } finally { executor.shutdownNow(); TestTransaction.start(); }
        assertEquals(1, events.findBySession_IdOrderByDetectedAtDescIdDesc(session.getId()).size());
    }
}
