package com.example.capstone.event;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.controller.ChildEventController;
import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.service.ChildEventService;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import(ChildEventService.class)
class ChildEventTests {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ChildEventService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ChildEventController(service)).build();
    }

    private Child child() {
        Child child = Child.builder().nickname("test").build();
        entityManager.persist(child);
        return child;
    }

    private ObservationSession session(Child child) {
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        return session;
    }

    private ObservationEvent event(ObservationSession session, String detectedAt) {
        ObservationEvent event = ObservationEvent.detect(session, Instant.parse(detectedAt));
        entityManager.persist(event);
        return event;
    }

    @Test
    void returnsAllChildSessionsNewestFirstWithStableTiesAndExcludesOtherChildren() throws Exception {
        Child child = child();
        ObservationSession completedSession = session(child);
        ObservationEvent older = event(completedSession, "2026-11-01T06:00:00Z");
        ReflectionTestUtils.setField(older, "status", EventStatus.CLOSED);
        completedSession.end();
        ObservationSession observingSession = session(child);
        ObservationEvent newer = event(observingSession, "2026-11-03T06:00:00Z");
        ObservationEvent tied = event(observingSession, "2026-11-03T06:00:00Z");
        event(session(child()), "2026-11-04T06:00:00Z");
        Long childId = child.getId();
        Long completedSessionId = completedSession.getId();
        Long olderId = older.getId();
        Long newerId = newer.getId();
        Long tiedId = tied.getId();
        entityManager.flush();
        entityManager.clear();

        mvc.perform(get("/children/{id}/events", childId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].eventId").value(tiedId))
                .andExpect(jsonPath("$[0].detectedAt").value("2026-11-03T06:00:00Z"))
                .andExpect(jsonPath("$[0].status").value("DETECTED"))
                .andExpect(jsonPath("$[1].eventId").value(newerId))
                .andExpect(jsonPath("$[2].eventId").value(olderId))
                .andExpect(jsonPath("$[2].status").value("CLOSED"));
        assertEquals(EventStatus.CLOSED, entityManager.find(ObservationEvent.class, olderId).getStatus());
        assertEquals(EventStatus.DETECTED, entityManager.find(ObservationEvent.class, newerId).getStatus());
        assertEquals(SessionStatus.COMPLETED, entityManager.find(ObservationSession.class, completedSessionId).getStatus());
    }

    @Test
    void returnsEmptyArrayForChildWithoutSessions() throws Exception {
        mvc.perform(get("/children/{id}/events", child().getId()))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    @Test
    void returnsEmptyArrayForChildWhoseSessionsHaveNoEvents() throws Exception {
        Child child = child();
        session(child);
        event(session(child()), "2026-11-04T06:00:00Z");
        mvc.perform(get("/children/{id}/events", child.getId()))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    @Test
    void returns404ForMissingChild() throws Exception {
        mvc.perform(get("/children/999999/events")).andExpect(status().isNotFound());
    }

    @Test
    void returns400ForInvalidChildId() throws Exception {
        mvc.perform(get("/children/not-a-number/events")).andExpect(status().isBadRequest());
    }
}
