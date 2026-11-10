package com.example.capstone.event.guidance;

import com.example.capstone.child.entity.*;
import com.example.capstone.event.ai.AiTestSupport;
import com.example.capstone.event.ai.service.*;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.*;
import com.example.capstone.event.guidance.controller.*;
import com.example.capstone.event.guidance.entity.*;
import com.example.capstone.event.guidance.repository.*;
import com.example.capstone.event.guidance.service.*;
import com.example.capstone.event.service.ObservationEventService;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;

import static com.example.capstone.event.ai.AiTestSupport.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, GuidanceGenerationTests.Config.class, ObservationEventService.class,
        GuidanceGenerationStore.class, GuidanceGenerationService.class, EventGuidanceService.class})
class GuidanceGenerationTests {
    @TestConfiguration static class Config {
        @Bean GuidanceGenerator guidanceGenerator() { return mock(GuidanceGenerator.class); }
    }
    @Autowired EntityManager em;
    @Autowired SituationService situations;
    @Autowired EventAiStore aiStore;
    @Autowired ObservationEventService events;
    @Autowired GuidanceGenerationService service;
    @Autowired GuidanceGenerationStore store;
    @Autowired EventGuidanceService query;
    @Autowired GuidanceGenerator generator;
    @Autowired GuidanceGenerationRepository runs;
    @Autowired EventGuidanceRepository guidances;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(generator);
        when(generator.generate(anyLong(), any())).thenReturn(ready());
        mvc = MockMvcBuilders.standaloneSetup(new GuidanceGenerationController(service, store),
                new EventGuidanceController(query), new ObservationEventController(events)).build();
    }

    ObservationEvent event(boolean confirmed) {
        Child child = Child.builder().nickname("테스트").age(7).speechLevel("짧은 문장")
                .activities(List.of("블록")).stimuli(List.of("큰 소리"))
                .avoidMethods(List.of(AvoidMethod.builder().method("재촉하기").reason("불편해함").build()))
                .supportMethods(List.of(SupportMethod.builder().method("충분히 기다리기")
                        .applicableSituation("활동 전환 시").expertRecommended(true).build(),
                        SupportMethod.builder().method("일반 선호 방법").expertRecommended(false).build())).build();
        em.persist(child);
        ObservationSession session = ObservationSession.start(child);
        em.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.now());
        em.persist(event);
        if (confirmed) {
            event.confirmInitially(InitialConfirmation.DISTRESS_CONFIRMED);
            situations.supplementText(event.getId(), "활동 전환 중 아이가 더 하고 싶다고 말했어요");
            situations.confirm(event.getId(), event.getCurrentSituation().getId(), true);
        }
        return event;
    }

    ObjectNode ready() {
        return (ObjectNode) JSON.readTree("""
            {"model":"test","status":"READY","summary":"활동 전환 상황","questions":[],"withheldReason":null,
             "review":{"approved":true,"reason":"근거 및 적용 조건 검토"},"ranking":[{"chunkId":"WHO_1","score":3.0}],
             "evidence":[{"referenceId":"WHO_1","text":"아이에게 충분한 시간을 주세요.","title":"WHO CST 번역 초안",
                          "url":"https://example.org/who.pdf","pdfPages":[12],"translationStatus":"translation_draft","requiredIds":[]}],
             "candidates":[{"title":"기다리기","description":"충분한 시간을 주세요.","applicableWhen":"활동을 전환할 때",
                "sources":[{"sourceType":"WHO_CST","referenceId":"WHO_1","quote":"충분한 시간을 주세요"},
                           {"sourceType":"EXPERT","referenceId":"SUPPORT_0","quote":"충분히 기다리기"}]}]}
            """);
    }

    @Test void postSnapshotsProfileAndSourcesAndGetNeverGenerates() throws Exception {
        Long id = event(true).getId();
        TestTransaction.flagForCommit(); TestTransaction.end();
        when(generator.generate(eq(id), any())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            JsonNode input = call.getArgument(1);
            assertEquals("재촉하기", input.path("childProfile").path("avoidMethods").get(0).path("method").asString());
            assertEquals(1, input.path("expertInstructions").size());
            assertEquals("활동 전환 시", input.path("expertInstructions").get(0).path("applicableSituation").asString());
            assertTrue(input.path("environmentalAudio").isNull());
            return ready();
        });
        mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.candidates[0].applicableWhen").value("활동을 전환할 때"))
                .andExpect(jsonPath("$.candidates[0].sources[0].pdfPages[0]").value(12))
                .andExpect(jsonPath("$.candidates[0].sources[0].url").value("https://example.org/who.pdf"))
                .andExpect(jsonPath("$.candidates[0].sources[1].sourceType").value("EXPERT"))
                .andExpect(jsonPath("$.candidates[0].sources[1].url").doesNotExist());
        for (int index = 0; index < 2; index++) mvc.perform(get("/events/{id}/guidance", id)).andExpect(status().isOk());
        mvc.perform(get("/events/{id}/guidance/generation", id)).andExpect(jsonPath("$.status").value("COMPLETED"));
        verify(generator, times(1)).generate(eq(id), any());
        TestTransaction.start();
        GuidanceGeneration run = runs.findFirstByEvent_IdOrderByIdDesc(id).orElseThrow();
        assertTrue(run.getInputJson().contains("충분히 기다리기"));
        assertTrue(run.getResultJson().contains("translation_draft"));
        assertEquals(EventStatus.GUIDANCE_READY, em.find(ObservationEvent.class, id).getStatus());
    }

    @Test void initialChoicesAndMissingSituationBlockBeforeGenerator() throws Exception {
        for (InitialConfirmation choice : new InitialConfirmation[]{null, InitialConfirmation.UNCERTAIN, InitialConfirmation.FALSE_ALARM, InitialConfirmation.DISTRESS_CONFIRMED}) {
            ObservationEvent event = event(false);
            if (choice != null) event.confirmInitially(choice);
            mvc.perform(post("/events/{id}/guidance", event.getId())).andExpect(status().isConflict());
        }
        verifyNoInteractions(generator);
    }

    @Test void unmatchedOrOutdatedSituationBlocksGeneration() throws Exception {
        ObservationEvent event = event(true);
        situations.confirm(event.getId(), event.getCurrentSituation().getId(), false);
        mvc.perform(post("/events/{id}/guidance", event.getId())).andExpect(status().isConflict());
        situations.supplementText(event.getId(), "새로운 상황 설명");
        mvc.perform(post("/events/{id}/guidance", event.getId())).andExpect(status().isConflict());
        verifyNoInteractions(generator);
    }

    @Test void duplicateAndConcurrentGenerationDoNotRepeatPaidCall() throws Exception {
        Long id = event(true).getId();
        service.generate(id);
        mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isConflict());
        verify(generator, times(1)).generate(eq(id), any());
        Long second = event(true).getId();
        var job = store.begin(second);
        assertThrows(ResponseStatusException.class, () -> aiStore.begin(second,
                com.example.capstone.event.ai.entity.AiInputKind.FEEDBACK_TEXT, "피드백", null, null));
        mvc.perform(post("/events/{id}/guidance", second)).andExpect(status().isConflict());
        mvc.perform(patch("/events/{id}/context", second).contentType(MediaType.APPLICATION_JSON)
                .content("{\"guardianContext\":\"새 상황\"}")).andExpect(status().isConflict());
        store.fail(job.id(), "TEST_CANCEL");
    }

    @Test void providerFailureIsFailedNotWithheldAndExplicitPostCanRetry() throws Exception {
        Long id = event(true).getId();
        when(generator.generate(eq(id), any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "test failure"));
        mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isBadGateway());
        assertEquals("HTTP_502", store.latest(id).failureCode());
        assertEquals(GuidanceGeneration.Status.FAILED, store.latest(id).status());
        assertTrue(guidances.findByEvent_Id(id).isEmpty());
        assertEquals(EventStatus.CONTEXT_CONFIRMED, em.find(ObservationEvent.class, id).getStatus());
        when(generator.generate(eq(id), any())).thenReturn(ready());
        mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isCreated());
    }

    @Test void sourceHallucinationsMissingLinksAndUnapprovedDraftAreRejected() throws Exception {
        for (int variant = 0; variant < 6; variant++) {
            ObjectNode draft = ready();
            ObjectNode source = (ObjectNode) draft.path("candidates").get(0).path("sources").get(0);
            if (variant == 0) source.put("referenceId", "FABRICATED");
            if (variant == 1) source.put("quote", "없는 근거");
            if (variant == 2) ((ObjectNode) draft.path("review")).put("approved", false);
            if (variant == 3) ((ObjectNode) draft.path("evidence").get(0)).putArray("requiredIds").add("MISSING");
            if (variant == 4) ((ObjectNode) draft.path("evidence").get(0)).putArray("pdfPages").add(-1);
            if (variant == 5) source.put("sourceType", "INVENTED");
            Long id = event(true).getId();
            when(generator.generate(eq(id), any())).thenReturn(draft);
            mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isBadGateway());
            assertTrue(guidances.findByEvent_Id(id).isEmpty());
            assertEquals(GuidanceGeneration.Status.FAILED, store.latest(id).status());
        }
    }

    @Test void withheldQuestionsAreSavedWithoutCandidates() throws Exception {
        Long id = event(true).getId();
        ObjectNode withheld = ready();
        withheld.put("status", "WITHHELD").put("withheldReason", "지침 적용 조건이 불명확합니다.");
        withheld.putArray("candidates");
        withheld.putArray("questions").add("전문가 지침은 어떤 상황에 적용하나요?");
        when(generator.generate(eq(id), any())).thenReturn(withheld);
        mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WITHHELD"))
                .andExpect(jsonPath("$.candidates").isEmpty()).andExpect(jsonPath("$.questions[0]").isNotEmpty());
        assertEquals(EventStatus.GUIDANCE_WITHHELD, em.find(ObservationEvent.class, id).getStatus());
        assertEquals(GuidanceGeneration.Status.COMPLETED, store.latest(id).status());
    }

    @Test void profileChangeInvalidatesCurrentGuidanceAndPreservesOldSnapshotOnRegeneration() throws Exception {
        ObservationEvent event = event(true);
        Long id = event.getId();
        service.generate(id);
        event.getSession().getChild().updateProfile("수정된 프로필", null, null, null, null, null, null, null, null);
        mvc.perform(get("/events/{id}/guidance", id)).andExpect(jsonPath("$.status").value("PENDING"));
        service.generate(id);
        GuidanceGeneration latest = runs.findFirstByEvent_IdOrderByIdDesc(id).orElseThrow();
        assertNotNull(latest.getPreviousGuidanceJson());
        assertTrue(latest.getInputJson().contains("수정된 프로필"));
        assertEquals(1, guidances.findByEvent_Id(id).orElseThrow().getCandidates().size());
    }

    @Test void profileChangedDuringExternalCallCannotPublishStaleGuidance() throws Exception {
        ObservationEvent event = event(true);
        Long id = event.getId();
        when(generator.generate(eq(id), any())).thenAnswer(call -> {
            event.getSession().getChild().updateProfile("변경됨", null, null, null, null, null, null, null, null);
            return ready();
        });
        mvc.perform(post("/events/{id}/guidance", id)).andExpect(status().isConflict());
        assertTrue(guidances.findByEvent_Id(id).isEmpty());
        assertEquals("HTTP_409", store.latest(id).failureCode());
    }

    @Test void missingEventAndGenerationAre404() throws Exception {
        mvc.perform(post("/events/999999/guidance")).andExpect(status().isNotFound());
        mvc.perform(get("/events/999999/guidance/generation")).andExpect(status().isNotFound());
        mvc.perform(get("/events/{id}/guidance/generation", event(false).getId())).andExpect(status().isNotFound());
        verifyNoInteractions(generator);
    }

    @Test void explicitRegenerationArchivesPreviouslyShownCandidates() throws Exception {
        Long id = event(true).getId();
        service.generate(id);
        mvc.perform(post("/events/{id}/guidance", id).param("regenerate", "true"))
                .andExpect(status().isCreated());
        GuidanceGeneration run = runs.findFirstByEvent_IdOrderByIdDesc(id).orElseThrow();
        assertTrue(run.getPreviousGuidanceJson().contains("WHO_1"));
        verify(generator, times(2)).generate(eq(id), any());
    }
}
