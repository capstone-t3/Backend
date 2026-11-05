package com.example.capstone.session;

import com.example.capstone.analysis.controller.AnalysisController;
import com.example.capstone.child.entity.Child;
import com.example.capstone.notification.FcmNotificationService;
import com.example.capstone.sensor.controller.SensorController;
import com.example.capstone.sensor.service.SensorStreamService;
import com.example.capstone.session.controller.SessionStatusController;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.service.ObservationSessionService;
import com.example.capstone.session.telemetry.repository.DummyAnalysisReceiptRepository;
import com.example.capstone.session.telemetry.repository.SensorBatchReceiptRepository;
import com.example.capstone.session.telemetry.service.SessionTelemetryService;
import com.example.capstone.session.telemetry.service.TelemetryRecorder;
import jakarta.persistence.EntityManager;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({SessionTelemetryTests.JsonConfiguration.class, TelemetryRecorder.class, SessionTelemetryService.class,
        ObservationSessionService.class, SensorStreamService.class})
class SessionTelemetryTests {
    private static final Instant NOW = Instant.parse("2026-11-05T03:10:00Z");

    @TestConfiguration
    static class JsonConfiguration {
        @Bean
        JsonMapper jsonMapper() { return JsonMapper.builder().build(); }
    }

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ObservationSessionService sessions;
    @Autowired
    private SensorStreamService sensorStream;
    @Autowired
    private TelemetryRecorder recorder;
    @Autowired
    private SensorBatchReceiptRepository batches;
    @Autowired
    private DummyAnalysisReceiptRepository dummyResults;
    @MockitoBean
    private Clock clock;
    @MockitoBean
    private StringRedisTemplate redis;
    @MockitoBean
    private FcmNotificationService notifications;

    @SuppressWarnings("unchecked")
    private final StreamOperations<String, Object, Object> stream = mock(StreamOperations.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        when(redis.opsForStream()).thenReturn(stream);
        when(stream.add(eq("sensor:stream"), anyMap())).thenReturn(RecordId.of("1-0"));
        mvc = MockMvcBuilders.standaloneSetup(new SessionStatusController(sessions),
                new SensorController(sensorStream), new AnalysisController(notifications, recorder)).build();
    }

    private Long session() {
        Child child = Child.builder().nickname("하늘").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        return session.getId();
    }

    private String batch(Long binding, String source) {
        return """
                {"subjectId":"S2","sessionId":"%s",%s
                 "sequence":0,"startOffsetMs":0,"durationMs":1000,"sentAt":"2099-01-01T00:00:00Z",
                 "bvp":[1.0],"acc":[{"x":1.0,"y":2.0,"z":3.0}],"eda":[1.0]}
                """.formatted(source, binding == null ? "" : "\"observationSessionId\":" + binding + ",");
    }

    private String dummy(Long binding, String source) {
        return """
                {"resultId":"dummy-result","sessionId":"%s","subjectId":"S2",%s
                 "startOffsetMs":0,"endOffsetMs":10000,"state":"DUMMY_TEST","isDummy":true}
                """.formatted(source, binding == null ? "" : "\"observationSessionId\":" + binding + ",");
    }

    @Test
    void observingWithoutEvidenceIsUnknownAndDoesNotClaimRecording() throws Exception {
        Long id = session();
        mvc.perform(get("/sessions/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OBSERVING"))
                .andExpect(jsonPath("$.signalReception.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.analysis.status").value("UNKNOWN"))
                .andExpect(content().json("{\"signalReception\":{\"lastReceivedAt\":null},\"analysis\":{\"lastActualResultAt\":null,\"lastDummyResult\":null}}"))
                .andExpect(jsonPath("$.recordingStatus").doesNotExist());
    }

    @Test
    void acceptedLinkedBatchIsReceivingThenStaleUsingServerTimeAndExactBoundary() throws Exception {
        Long id = session();
        mvc.perform(post("/api/v1/sensor-batches").contentType(MediaType.APPLICATION_JSON).content(batch(id, "replay-run")))
                .andExpect(status().isAccepted());
        entityManager.flush();
        entityManager.clear();
        for (long elapsed : new long[] {0, 15, 16}) {
            when(clock.instant()).thenReturn(NOW.plusSeconds(elapsed));
            mvc.perform(get("/sessions/{id}", id))
                    .andExpect(jsonPath("$.signalReception.status").value(elapsed <= 15 ? "RECEIVING" : "STALE"))
                    .andExpect(jsonPath("$.signalReception.lastReceivedAt").value(NOW.toString()))
                    .andExpect(jsonPath("$.signalReception.timeoutSeconds").value(15))
                    .andExpect(jsonPath("$.signalReception.sourceSessionId").value("replay-run"))
                    .andExpect(jsonPath("$.analysis.status").value("UNKNOWN"));
        }
        assertEquals(1, batches.count());
    }

    @Test
    void legacySourceIdsAreNotGuessedAsDatabaseIds() throws Exception {
        Long id = session();
        mvc.perform(post("/api/v1/sensor-batches").contentType(MediaType.APPLICATION_JSON).content(batch(null, id.toString())))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON).content(dummy(null, id.toString())))
                .andExpect(status().isAccepted());
        mvc.perform(get("/sessions/{id}", id))
                .andExpect(jsonPath("$.signalReception.status").value("UNKNOWN"))
                .andExpect(content().json("{\"analysis\":{\"lastDummyResult\":null}}"));
        assertEquals(1, batches.count());
        assertNull(batches.findAll().get(0).getObservationSession());
    }

    @Test
    void dummyResultIsExplicitAndNeverMakesActualAnalysisHealthyOrUpdatesOnRetry() throws Exception {
        Long id = session();
        String body = dummy(id, "replay-run");
        mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted());
        when(clock.instant()).thenReturn(NOW.plusSeconds(30));
        mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted());
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/sessions/{id}", id))
                .andExpect(jsonPath("$.analysis.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.analysis.lastDummyResult.isDummy").value(true))
                .andExpect(jsonPath("$.analysis.lastDummyResult.state").value("DUMMY_TEST"))
                .andExpect(jsonPath("$.analysis.lastDummyResult.receivedAt").value(NOW.toString()))
                .andExpect(content().json("{\"analysis\":{\"lastActualResultAt\":null}}"));
        assertEquals(1, dummyResults.count());
    }

    @Test
    void otherSessionsReceiptsAreExcluded() throws Exception {
        Long first = session();
        Long second = session();
        mvc.perform(post("/api/v1/sensor-batches").contentType(MediaType.APPLICATION_JSON).content(batch(first, "replay-run")))
                .andExpect(status().isAccepted());
        mvc.perform(get("/sessions/{id}", second))
                .andExpect(jsonPath("$.signalReception.status").value("UNKNOWN"));
    }

    @Test
    void missingExplicitBindingReturns404BeforeQueueOrNotification() throws Exception {
        mvc.perform(post("/api/v1/sensor-batches").contentType(MediaType.APPLICATION_JSON).content(batch(999999L, "replay-run")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON).content(dummy(999999L, "replay-run")))
                .andExpect(status().isNotFound());
        verifyNoInteractions(stream, notifications);
        assertEquals(0, batches.count());
    }

    @Test
    void failedQueueDoesNotCreateReceivingEvidence() throws Exception {
        Long id = session();
        when(stream.add(eq("sensor:stream"), anyMap())).thenReturn(null);
        assertThrows(ServletException.class, () -> mvc.perform(post("/api/v1/sensor-batches")
                .contentType(MediaType.APPLICATION_JSON).content(batch(id, "replay-run"))));
        assertEquals(0, batches.count());
        mvc.perform(get("/sessions/{id}", id)).andExpect(jsonPath("$.signalReception.status").value("UNKNOWN"));
    }

    @Test
    void unsupportedActualResultAndInvalidBindingAreRejected() throws Exception {
        Long id = session();
        mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON)
                        .content(dummy(id, "replay-run").replace("true", "false").replace("DUMMY_TEST", "STRESS")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/sensor-batches").contentType(MediaType.APPLICATION_JSON).content(batch(-1L, "replay-run")))
                .andExpect(status().isBadRequest());
        assertEquals(0, dummyResults.count());
        verifyNoInteractions(notifications);
    }
}
