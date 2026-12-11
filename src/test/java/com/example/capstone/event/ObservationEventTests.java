package com.example.capstone.event;

import com.example.capstone.event.ai.AiTestSupport;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.repository.ObservationEventRepository;
import com.example.capstone.event.service.ObservationEventService;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import com.example.capstone.session.repository.ObservationSessionRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@org.springframework.context.annotation.Import({AiTestSupport.class, ObservationEventService.class})
class ObservationEventTests {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ObservationSessionRepository sessions;
    @Autowired
    private ObservationEventRepository events;

    @Autowired
    private ObservationEventService eventService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ObservationEventController(
                eventService)).build();
    }

    private ObservationSession session() {
        Child child = Child.builder().nickname("test").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        return session;
    }

    private ObservationEvent event(ObservationSession session, String detectedAt, EventStatus status) {
        ObservationEvent event = BeanUtils.instantiateClass(ObservationEvent.class);
        ReflectionTestUtils.setField(event, "session", session);
        ReflectionTestUtils.setField(event, "detectedAt", Instant.parse(detectedAt));
        ReflectionTestUtils.setField(event, "status", status);
        entityManager.persist(event);
        return event;
    }

    @Test
    void createsDetectedEventAndCanReadItBack() throws Exception {
        ObservationSession session = session();
        Long sessionId = session.getId();
        long before = events.count();
        var result = mvc.perform(post("/sessions/{id}/events", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"detectedAt\":\"2026-11-01T06:45:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId").isNumber())
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.childId").value(session.getChild().getId()))
                .andExpect(jsonPath("$.detectedAt").value("2026-11-01T06:45:00Z"))
                .andExpect(jsonPath("$.status").value("DETECTED"))
                .andExpect(content().json("{\"summary\":null,\"actualResponse\":null,\"outcome\":null}"))
                .andReturn();
        entityManager.flush();
        entityManager.clear();
        assertEquals(before + 1, events.count());
        String location = result.getResponse().getHeader("Location");
        assertNotNull(location);
        assertTrue(location.startsWith("/events/"));
        mvc.perform(get(location))
                .andExpect(status().isOk())
                .andExpect(content().json(result.getResponse().getContentAsString()));
        mvc.perform(get("/sessions/{id}/events", sessionId))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("DETECTED"));
        assertEquals(SessionStatus.OBSERVING,
                sessions.findById(sessionId).orElseThrow().getStatus());
    }

    @Test
    void creationReturns404ForMissingSessionWithoutSaving() throws Exception {
        long before = events.count();
        mvc.perform(post("/sessions/999999/events").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"detectedAt\":\"2026-11-01T06:45:00Z\"}"))
                .andExpect(status().isNotFound());
        assertEquals(before, events.count());
    }

    @Test
    void rejectsCreationForCompletedOrCancelledSession() throws Exception {
        ObservationSession session = session();
        session.end();
        long before = events.count();
        for (var state : new SessionStatus[] {
                SessionStatus.COMPLETED,
                SessionStatus.CANCELLED
        }) {
            ReflectionTestUtils.setField(session, "status", state);
            mvc.perform(post("/sessions/{id}/events", session.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"detectedAt\":\"2026-11-01T06:45:00Z\"}"))
                    .andExpect(status().isConflict());
        }
        assertEquals(before, events.count());
    }

    @Test
    void rejectsMissingOrInvalidDetectedAtWithoutSaving() throws Exception {
        ObservationSession session = session();
        long before = events.count();
        for (String body : new String[] {"", "{}", "{\"detectedAt\":null}",
                "{\"detectedAt\":\"invalid\"}"}) {
            mvc.perform(post("/sessions/{id}/events", session.getId())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertEquals(before, events.count());
    }

    @Test
    void listsOnlyRequestedSessionInNewestOrder() throws Exception {
        ObservationSession session = session();
        ObservationEvent older = event(session, "2026-11-01T06:00:00Z", EventStatus.DETECTED);
        ObservationEvent newer = event(session, "2026-11-01T07:00:00Z", EventStatus.ANALYZING);
        event(session(), "2026-11-01T08:00:00Z", EventStatus.CLOSED);
        Long sessionId = session.getId();
        Long olderId = older.getId();
        Long newerId = newer.getId();
        entityManager.flush();
        entityManager.clear();

        mvc.perform(get("/sessions/{id}/events", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].eventId").value(newerId))
                .andExpect(jsonPath("$[0].detectedAt").value("2026-11-01T07:00:00Z"))
                .andExpect(jsonPath("$[0].status").value("ANALYZING"))
                .andExpect(jsonPath("$[1].eventId").value(olderId))
                .andExpect(jsonPath("$[1].status").value("DETECTED"));
        assertEquals(3, events.count());
        assertEquals(EventStatus.ANALYZING, events.findById(newerId).orElseThrow().getStatus());
    }

    @Test
    void returnsDetailWithSessionAndChild() throws Exception {
        ObservationSession session = session();
        ObservationEvent event = event(session, "2026-11-01T06:00:00Z", EventStatus.GUIDANCE_WITHHELD);
        Long id = event.getId();
        Long sessionId = session.getId();
        Long childId = session.getChild().getId();
        entityManager.flush();
        entityManager.clear();

        mvc.perform(get("/events/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"eventId":%d,"sessionId":%d,"childId":%d,
                         "detectedAt":"2026-11-01T06:00:00Z","status":"GUIDANCE_WITHHELD",
                         "summary":null,"actualResponse":null,"outcome":null}
                        """.formatted(id, sessionId, childId)));
        assertEquals("GUIDANCE_WITHHELD", entityManager.createNativeQuery(
                "select status from observation_events where id = :id")
                .setParameter("id", id).getSingleResult());
    }

    @Test
    void returnsRecordedSummaryResponseAndEveryOutcome() throws Exception {
        ObservationSession session = session();
        for (EventOutcome outcome : EventOutcome.values()) {
            ObservationEvent event = event(session, "2026-11-01T06:45:00Z", EventStatus.CLOSED);
            ReflectionTestUtils.setField(event, "summary", "큰 소리가 난 직후 아이가 귀를 막았던 상황");
            ReflectionTestUtils.setField(event, "actualResponse", "조용한 방으로 옮기고 헤드셋을 줬어요");
            ReflectionTestUtils.setField(event, "outcome", outcome);
            Long id = event.getId();
            entityManager.flush();
            entityManager.clear();

            mvc.perform(get("/events/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CLOSED"))
                    .andExpect(jsonPath("$.summary").value("큰 소리가 난 직후 아이가 귀를 막았던 상황"))
                    .andExpect(jsonPath("$.actualResponse").value("조용한 방으로 옮기고 헤드셋을 줬어요"))
                    .andExpect(jsonPath("$.outcome").value(outcome.name()));
            assertEquals(outcome.name(), entityManager.createNativeQuery(
                    "select outcome from observation_events where id = :id")
                    .setParameter("id", id).getSingleResult());
        }
    }

    @Test
    void returnsEmptyArrayForSessionWithoutEvents() throws Exception {
        ObservationSession session = session();
        event(session(), "2026-11-01T06:00:00Z", EventStatus.CLOSED);
        mvc.perform(get("/sessions/{id}/events", session.getId()))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void returns404ForMissingSession() throws Exception {
        mvc.perform(get("/sessions/999999/events")).andExpect(status().isNotFound());
    }

    @Test
    void returns404ForMissingEvent() throws Exception {
        mvc.perform(get("/events/999999")).andExpect(status().isNotFound());
    }
}
