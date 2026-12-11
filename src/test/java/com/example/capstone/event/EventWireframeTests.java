package com.example.capstone.event;

import com.example.capstone.event.ai.AiTestSupport;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.controller.ChildEventController;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.*;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import com.example.capstone.event.feedback.service.FeedbackExtractor;
import com.example.capstone.event.feedback.service.FeedbackStore;
import com.example.capstone.event.service.ChildEventService;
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
@Import({AiTestSupport.class, ObservationEventService.class, ChildEventService.class, FeedbackStore.class})
class EventWireframeTests {
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ObservationEventService service;
    @Autowired
    private ChildEventService childEvents;
    @Autowired
    private FeedbackStore feedbackStore;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ObservationEventController(service), new ChildEventController(childEvents)).build();
    }

    private ObservationEvent event() {
        Child child = Child.builder().nickname("하늘").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.parse("2026-11-05T03:10:00Z"));
        entityManager.persist(event);
        return event;
    }

    @Test
    void threeExplicitChoicesUseSeparateConfirmationAndKeepEffectAndProcessingStatus() throws Exception {
        for (InitialConfirmation choice : InitialConfirmation.values()) {
            ObservationEvent event = event();
            event.recordFeedback("기존 대응", EventOutcome.INEFFECTIVE);
            Long id = event.getId();
            mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmation\":\"" + choice.name() + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.initialConfirmation").value(choice.name()))
                    .andExpect(jsonPath("$.initiallyConfirmedAt").isNotEmpty())
                    .andExpect(jsonPath("$.status").value("DETECTED"))
                    .andExpect(jsonPath("$.outcome").value("INEFFECTIVE"))
                    .andExpect(jsonPath("$.actualResponse").value("기존 대응"));
            entityManager.flush();
            entityManager.clear();
            assertEquals(choice, entityManager.find(ObservationEvent.class, id).getInitialConfirmation());
        }
    }

    @Test
    void uncertainCanBeResolvedLaterWithoutTreatingItAsDistressOrFeedback() throws Exception {
        for (String choice : new String[] {"DISTRESS_CONFIRMED", "FALSE_ALARM"}) {
            Long id = event().getId();
            mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"confirmation\":\"UNCERTAIN\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.initialConfirmation").value("UNCERTAIN"))
                    .andExpect(content().json("{\"outcome\":null,\"status\":\"DETECTED\"}"));
            mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"confirmation\":\"" + choice + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.initialConfirmation").value(choice));
        }
    }

    @Test
    void repeatingSameInitialChoiceIsIdempotentAndChangingItReturns409() throws Exception {
        Long id = event().getId();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmation\":\"FALSE_ALARM\"}"))
                    .andExpect(status().isOk()).andExpect(content().json("{\"outcome\":null}"));
        }
        Instant confirmedAt = entityManager.find(ObservationEvent.class, id).getInitiallyConfirmedAt();
        mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmation\":\"DISTRESS_CONFIRMED\"}"))
                .andExpect(status().isConflict());
        assertEquals(confirmedAt, entityManager.find(ObservationEvent.class, id).getInitiallyConfirmedAt());
    }

    @Test
    void laterFeedbackCannotOverwriteInitialConfirmation() throws Exception {
        Long id = event().getId();
        mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmation\":\"FALSE_ALARM\"}"))
                .andExpect(status().isOk());
        feedbackStore.save(id, new FeedbackExtractor.Result("잘 모르겠어요", null, EventOutcome.UNKNOWN,
                null, null, "test-model", FeedbackInputType.TEXT));
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.initialConfirmation").value("FALSE_ALARM"))
                .andExpect(jsonPath("$.outcome").value("UNKNOWN"));
    }

    @Test
    void absentOrInvalidChoiceDoesNotBecomeFalseAlarmAndMissingEventIs404() throws Exception {
        Long id = event().getId();
        for (String body : new String[] {"{}", "{\"confirmation\":null}", "{\"confirmation\":\"COMPLETED\"}"}) {
            mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertNull(entityManager.find(ObservationEvent.class, id).getInitialConfirmation());
        mvc.perform(post("/events/999999/confirmation").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmation\":\"FALSE_ALARM\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void bothListsIncludeOnlySummaryAndOutcomeWithoutGuardianContext() throws Exception {
        ObservationEvent event = event();
        ReflectionTestUtils.setField(event, "summary", "큰 소리가 있었던 상황");
        event.updateContext("목록에 노출하면 안 되는 보호자 원문");
        event.recordFeedback("방으로 이동", EventOutcome.EFFECTIVE);
        Long sessionId = event.getSession().getId();
        Long childId = event.getSession().getChild().getId();
        entityManager.flush();
        entityManager.clear();
        for (String path : new String[] {"/sessions/" + sessionId + "/events", "/children/" + childId + "/events"}) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].summary").value("큰 소리가 있었던 상황"))
                    .andExpect(jsonPath("$[0].outcome").value("EFFECTIVE"))
                    .andExpect(jsonPath("$[0].guardianContext").doesNotExist());
        }
    }

    @Test
    void missingSummaryAndOutcomeAreNullInBothLists() throws Exception {
        ObservationEvent event = event();
        for (String path : new String[] {"/sessions/" + event.getSession().getId() + "/events",
                "/children/" + event.getSession().getChild().getId() + "/events"}) {
            mvc.perform(get(path)).andExpect(content().json("[{\"summary\":null,\"outcome\":null}]"));
        }
    }
}
