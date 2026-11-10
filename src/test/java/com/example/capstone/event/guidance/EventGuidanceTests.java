package com.example.capstone.event.guidance;

import com.example.capstone.event.ai.AiTestSupport;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.guidance.controller.EventGuidanceController;
import com.example.capstone.event.guidance.entity.*;
import com.example.capstone.event.guidance.repository.EventGuidanceRepository;
import com.example.capstone.event.guidance.service.EventGuidanceService;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, EventGuidanceService.class, ObservationEventService.class})
class EventGuidanceTests {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private EventGuidanceService guidanceService;
    @Autowired
    private ObservationEventService eventService;
    @Autowired
    private EventGuidanceRepository guidances;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new EventGuidanceController(guidanceService),
                new ObservationEventController(eventService)).build();
    }

    private ObservationEvent event() {
        Child child = Child.builder().nickname("test").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.parse("2026-11-03T06:00:00Z"));
        event.confirmInitially(com.example.capstone.event.entity.InitialConfirmation.DISTRESS_CONFIRMED);
        entityManager.persist(event);
        return event;
    }

    private GuidanceCandidate candidate(String title) {
        return new GuidanceCandidate(title, "테스트용 후보 설명", List.of(
                new GuidanceSource("테스트 자료", "https://example.org/document", "테스트 참고 부분")));
    }

    @Test
    void returnsReadyCandidatesAndSourcesInStoredOrderWithoutChangingData() throws Exception {
        ObservationEvent event = event();
        ReflectionTestUtils.setField(event, "status", EventStatus.GUIDANCE_READY);
        GuidanceCandidate first = new GuidanceCandidate("첫 번째 후보", "첫 번째 설명", List.of(
                new GuidanceSource("첫 번째 자료", "https://example.org/first", "첫 번째 참고 부분"),
                new GuidanceSource("두 번째 자료", "https://example.org/second", null)));
        GuidanceCandidate second = candidate("두 번째 후보");
        EventGuidance guidance = guidances.save(EventGuidance.ready(event, List.of(first, second)));
        Long eventId = event.getId();
        Long guidanceId = guidance.getId();
        Long firstId = first.getId();
        Long secondId = second.getId();
        entityManager.flush();
        entityManager.clear();
        long count = guidances.count();

        mvc.perform(get("/events/{id}/guidance", eventId))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"eventId":%d,"status":"READY","candidates":[
                          {"id":%d,"title":"첫 번째 후보","description":"첫 번째 설명","sources":[
                            {"title":"첫 번째 자료","url":"https://example.org/first","section":"첫 번째 참고 부분"},
                            {"title":"두 번째 자료","url":"https://example.org/second","section":null}]},
                          {"id":%d,"title":"두 번째 후보","description":"테스트용 후보 설명","sources":[
                            {"title":"테스트 자료","url":"https://example.org/document","section":"테스트 참고 부분"}]}],
                         "withheldReason":null}
                        """.formatted(eventId, firstId, secondId)))
                .andExpect(jsonPath("$.candidates[0].id").value(firstId))
                .andExpect(jsonPath("$.candidates[1].id").value(secondId))
                .andExpect(jsonPath("$.candidates[0].sources[0].title").value("첫 번째 자료"));
        assertEquals(count, guidances.count());
        assertEquals(EventStatus.GUIDANCE_READY, entityManager.find(ObservationEvent.class, eventId).getStatus());
        assertEquals("READY", entityManager.createNativeQuery("select status from event_guidance where id = :id")
                .setParameter("id", guidanceId).getSingleResult());
    }

    @Test
    void returnsWithheldReasonAndEmptyCandidates() throws Exception {
        ObservationEvent event = event();
        String reason = "현재 상황에 맞는 대응 후보를 제시할 정보가 부족합니다.";
        guidances.save(EventGuidance.withheld(event, reason));
        Long id = event.getId();
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/events/{id}/guidance", id))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"eventId":%d,"status":"WITHHELD","candidates":[],
                         "withheldReason":"현재 상황에 맞는 대응 후보를 제시할 정보가 부족합니다."}
                        """.formatted(id)));
    }

    @Test
    void returnsPendingWhenNoResultExistsWithoutCreatingGuidance() throws Exception {
        Long id = event().getId();
        long before = guidances.count();
        mvc.perform(get("/events/{id}/guidance", id))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"eventId":%d,"status":"PENDING","candidates":[],"withheldReason":null}
                        """.formatted(id)));
        assertEquals(before, guidances.count());
        assertEquals(EventStatus.DETECTED, entityManager.find(ObservationEvent.class, id).getStatus());
    }

    @Test
    void returns404ForMissingEvent() throws Exception {
        mvc.perform(get("/events/999999/guidance")).andExpect(status().isNotFound());
    }

    @Test
    void excludesOtherEventsGuidance() throws Exception {
        ObservationEvent first = event();
        ObservationEvent second = event();
        guidances.save(EventGuidance.ready(first, List.of(candidate("첫 사건 후보"))));
        guidances.save(EventGuidance.withheld(second, "두 번째 사건의 보류 사유"));
        Long firstId = first.getId();
        Long secondId = second.getId();
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/events/{id}/guidance", firstId))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.candidates.length()").value(1))
                .andExpect(jsonPath("$.candidates[0].title").value("첫 사건 후보"));
        mvc.perform(get("/events/{id}/guidance", secondId))
                .andExpect(jsonPath("$.status").value("WITHHELD"))
                .andExpect(jsonPath("$.candidates").isEmpty())
                .andExpect(jsonPath("$.withheldReason").value("두 번째 사건의 보류 사유"));
    }

    @Test
    void guardianCorrectionMakesOldReadyOrWithheldResultPendingWithoutDeletingIt() throws Exception {
        for (boolean ready : new boolean[] {true, false}) {
            ObservationEvent event = event();
            event.updateContext("이전 상황 설명");
            EventGuidance guidance = guidances.save(ready
                    ? EventGuidance.ready(event, List.of(candidate("이전 상황 후보")))
                    : EventGuidance.withheld(event, "이전 상황 보류 사유"));
            Long id = event.getId();
            Long guidanceId = guidance.getId();
            entityManager.flush();
            entityManager.clear();
            mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"guardianContext\":\"보호자가 정정한 새로운 상황\"}"))
                    .andExpect(status().isOk());
            entityManager.flush();
            entityManager.clear();
            mvc.perform(get("/events/{id}/guidance", id))
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.candidates").isEmpty())
                    .andExpect(content().json("{\"withheldReason\":null}"));
            assertEquals(ready ? GuidanceStatus.READY : GuidanceStatus.WITHHELD,
                    guidances.findById(guidanceId).orElseThrow().getStatus());
        }
    }

    @Test
    void changedSummaryAlsoMakesPreviousGuidancePending() throws Exception {
        ObservationEvent event = event();
        ReflectionTestUtils.setField(event, "summary", "이전 요약");
        guidances.save(EventGuidance.ready(event, List.of(candidate("이전 후보"))));
        ReflectionTestUtils.setField(event, "summary", "수정된 요약");
        Long id = event.getId();
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/events/{id}/guidance", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.candidates").isEmpty());
    }

    @Test
    void rejectsReadyWithoutCandidatesOrSourcesAndWithheldWithoutReason() {
        ObservationEvent event = event();
        assertThrows(IllegalArgumentException.class, () -> EventGuidance.ready(event, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new GuidanceCandidate("제목", "설명", List.of()));
        assertThrows(IllegalArgumentException.class, () -> EventGuidance.withheld(event, " "));
        assertThrows(IllegalArgumentException.class,
                () -> new GuidanceSource("자료", "javascript:alert(1)", "참고 부분"));
        assertThrows(IllegalArgumentException.class,
                () -> new GuidanceSource("자료", "/relative/url", "참고 부분"));
    }
}
