package com.example.capstone.event;

import com.example.capstone.event.ai.AiTestSupport;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.service.ObservationEventService;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, ObservationEventService.class})
class EventContextTests {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ObservationEventService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ObservationEventController(service)).build();
    }

    private ObservationEvent event() {
        Child child = Child.builder().nickname("test").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.parse("2026-11-03T06:00:00Z"));
        ReflectionTestUtils.setField(event, "status", EventStatus.AWAITING_CONFIRMATION);
        event.confirmInitially(com.example.capstone.event.entity.InitialConfirmation.DISTRESS_CONFIRMED);
        entityManager.persist(event);
        return event;
    }

    @Test
    void storesGuardianContextAndReanalysisWhilePreservingOtherEventData() throws Exception {
        ObservationEvent event = event();
        ReflectionTestUtils.setField(event, "summary", "큰 소리에 귀를 막은 것으로 추정");
        ReflectionTestUtils.setField(event, "actualResponse", "조용한 곳으로 이동");
        ReflectionTestUtils.setField(event, "outcome", EventOutcome.EFFECTIVE);
        Long id = event.getId();
        Long sessionId = event.getSession().getId();
        Long childId = event.getSession().getChild().getId();

        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"큰 소리가 아니라 헤드셋이 불편해서 귀를 만진 상황이에요.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(id))
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.childId").value(childId))
                .andExpect(jsonPath("$.guardianContext").value("큰 소리가 아니라 헤드셋이 불편해서 귀를 만진 상황이에요."))
                .andExpect(jsonPath("$.summary").value("상황 재정리"))
                .andExpect(jsonPath("$.actualResponse").value("조용한 곳으로 이동"))
                .andExpect(jsonPath("$.outcome").value("EFFECTIVE"))
                .andExpect(jsonPath("$.status").value("AWAITING_CONFIRMATION"));
        entityManager.flush();
        entityManager.clear();

        mvc.perform(get("/events/{id}", id))
                .andExpect(jsonPath("$.guardianContext").value("큰 소리가 아니라 헤드셋이 불편해서 귀를 만진 상황이에요."))
                .andExpect(jsonPath("$.detectedAt").value("2026-11-03T06:00:00Z"));
        assertEquals("상황 재정리", entityManager.find(ObservationEvent.class, id).getSummary());
    }

    @Test
    void acceptsContextWhenSummaryIsMissingAndReplacesPreviousGuardianContext() throws Exception {
        Long id = event().getId();
        mvc.perform(get("/events/{id}", id))
                .andExpect(content().json("{\"summary\":null,\"guardianContext\":null}"));
        for (String text : new String[] {"놀이를 멈춰서 속상해했어요.", "정정합니다. 장난감이 고장나서 속상해했어요."}) {
            mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"guardianContext\":\"" + text + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.guardianContext").value(text))
                    .andExpect(jsonPath("$.status").value("AWAITING_CONFIRMATION"));
            entityManager.flush();
            entityManager.clear();
            assertEquals(text, entityManager.find(ObservationEvent.class, id).getGuardianContext());
        }
    }

    @Test
    void rejectsInvalidContextWithoutChangingStoredInput() throws Exception {
        ObservationEvent event = event();
        event.updateContext("기존 보호자 설명");
        Long id = event.getId();
        for (String body : new String[] {"", "{}", "{\"guardianContext\":null}",
                "{\"guardianContext\":\"\"}", "{\"guardianContext\":\"   \"}",
                "{\"guardianContext\":\"" + "가".repeat(5001) + "\"}"}) {
            mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        entityManager.flush();
        entityManager.clear();
        assertEquals("기존 보호자 설명", entityManager.find(ObservationEvent.class, id).getGuardianContext());
    }

    @Test
    void acceptsContextAtMaximumLength() throws Exception {
        Long id = event().getId();
        String text = "가".repeat(5000);
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"" + text + "\"}"))
                .andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();
        assertEquals(text, entityManager.find(ObservationEvent.class, id).getGuardianContext());
    }

    @Test
    void returns404ForMissingEvent() throws Exception {
        mvc.perform(patch("/events/999999/context").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"보호자 상황 설명\"}"))
                .andExpect(status().isNotFound());
    }
}
