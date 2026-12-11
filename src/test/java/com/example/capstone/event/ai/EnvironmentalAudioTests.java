package com.example.capstone.event.ai;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.ai.controller.EventAudioController;
import com.example.capstone.event.ai.entity.EventAiRecord;
import com.example.capstone.event.ai.repository.EventAiRecordRepository;
import com.example.capstone.event.ai.service.*;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.*;
import com.example.capstone.event.guidance.service.GuidanceGenerationStore;
import com.example.capstone.event.service.ObservationEventService;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static com.example.capstone.event.ai.AiTestSupport.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, ObservationEventService.class, GuidanceGenerationStore.class})
class EnvironmentalAudioTests {
    @TempDir static Path directory;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.ai.audio-directory", () -> directory.toString());
    }
    @Autowired EntityManager em;
    @Autowired EnvironmentalAudioAnalyzer analyzer;
    @Autowired EventAiClient client;
    @Autowired ObservationEventService events;
    @Autowired SituationService situations;
    @Autowired EventAiRecordRepository records;
    @Autowired GuidanceGenerationStore guidance;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(client, analyzer);
        AiTestSupport.environmentalSituationBridge(client);
        when(client.transcribe(anyLong(), nullable(Long.class), any(), anyLong())).thenAnswer(call ->
                AiTestSupport.transcription(call.getArgument(1), call.getArgument(3), "더 할래"));
        when(client.inferSituation(anyLong(), nullable(JsonNode.class), nullable(String.class))).thenAnswer(call ->
                AiTestSupport.situation("상황 초안", call.getArgument(2) == null ? "더 할래" : call.getArgument(2),
                        call.getArgument(2) == null ? "INCIDENT_TRANSCRIPT" : "GUARDIAN_DESCRIPTION"));
        when(analyzer.analyze(anyLong(), anyLong(), any(), anyLong())).thenAnswer(call ->
                AiTestSupport.environmental(call.getArgument(1), call.getArgument(3), EnvironmentalAudioValidation.sha256(call.getArgument(2))));
        mvc = MockMvcBuilders.standaloneSetup(new EventAudioController(situations, events), new ObservationEventController(events)).build();
    }

    ObservationEvent event(InitialConfirmation choice) {
        Child child = Child.builder().nickname("테스트").build();
        em.persist(child);
        ObservationSession session = ObservationSession.start(child);
        em.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.now());
        em.persist(event);
        if (choice != null) event.confirmInitially(choice);
        return event;
    }
    MockMultipartFile audio() { return new MockMultipartFile("file", "watch.webm", "audio/webm", new byte[]{1,2,3}); }
    void upload(Long id) throws Exception {
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isCreated());
    }

    @Test void sameSourceFileAndTimelineArePreservedOutsideTransactions() throws Exception {
        var event = event(InitialConfirmation.DISTRESS_CONFIRMED);
        Long id = event.getId();
        Long sessionId = event.getSession().getId();
        TestTransaction.flagForCommit(); TestTransaction.end();
        AtomicReference<Path> environmentalSource = new AtomicReference<>();
        AtomicReference<Path> sttSource = new AtomicReference<>();
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            Path audioPath = call.getArgument(2);
            environmentalSource.set(audioPath);
            return AiTestSupport.environmental(sessionId, 30000, EnvironmentalAudioValidation.sha256(audioPath));
        }).when(analyzer).analyze(eq(id), eq(sessionId), any(), eq(30000L));
        when(client.transcribe(eq(id), eq(sessionId), any(), eq(30000L))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            sttSource.set(call.getArgument(2));
            return AiTestSupport.transcription(sessionId, 30000, "더 할래");
        });
        upload(id);
        assertNotNull(environmentalSource.get());
        assertEquals(environmentalSource.get(), sttSource.get());
        mvc.perform(get("/events/{id}/audio/environment", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.candidates[0].startOffsetMs").value(30000))
                .andExpect(jsonPath("$.scoreMeaning").value("MODEL_ACTIVATION_NOT_PROBABILITY"));
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.incidentAudio.transcription.segments[0].speaker").value("UNKNOWN"))
                .andExpect(jsonPath("$.incidentAudio.environmentalAudio.candidates[0].className").value("Whistling"))
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.status").value("FALLBACK_BEFORE_DETECTION"));
        verify(client, never()).inferSituation(eq(id), any(), any(), any());
        TestTransaction.start();
        assertNotNull(em.find(ObservationEvent.class, id).getIncidentInput().getEnvironmentalAudioJson());
    }

    @Test void failureAndInvalidOutputDoNotStopSttOrPretendSilence() throws Exception {
        for (int variant = 0; variant < 3; variant++) {
            var event = event(InitialConfirmation.DISTRESS_CONFIRMED);
            Long id = event.getId();
            final int selected = variant;
            doAnswer(call -> {
                if (selected == 0) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "test missing runtime");
                var result = AiTestSupport.environmental(call.getArgument(1), call.getArgument(3), EnvironmentalAudioValidation.sha256(call.getArgument(2)));
                if (selected == 1) result.put("inputSha256", "0".repeat(64));
                else ((tools.jackson.databind.node.ObjectNode) result.path("candidates").get(0)).put("score", 2.0);
                return result;
            }).when(analyzer).analyze(eq(id), anyLong(), any(), anyLong());
            upload(id);
            mvc.perform(get("/events/{id}/audio/environment", id)).andExpect(jsonPath("$.status").value("FAILED"))
                    .andExpect(jsonPath("$.message").value("환경음 분석을 사용할 수 없습니다. STT 전사문과 보호자 설명으로 상황을 확인해 주세요."))
                    .andExpect(jsonPath("$.failureCode").isNotEmpty()).andExpect(jsonPath("$.candidates").isEmpty());
            assertNotNull(event.getIncidentInput().getTranscriptionJson());
            assertEquals(EventAiRecord.Status.COMPLETED, event.getIncidentInput().getStatus());
            verify(client, never()).inferSituation(eq(id), any(), any(), any());
        }
    }

    @Test void silenceIsSuccessfulAnalysisWithEmptyCandidatesNotFailure() throws Exception {
        var event = event(InitialConfirmation.DISTRESS_CONFIRMED);
        Long id = event.getId();
        doAnswer(call -> {
            var result = AiTestSupport.environmental(call.getArgument(1), call.getArgument(3), EnvironmentalAudioValidation.sha256(call.getArgument(2)));
            result.put("status", "SILENCE").put("rmsDbfs", -120.0).putArray("candidates");
            return result;
        }).when(analyzer).analyze(eq(id), anyLong(), any(), anyLong());
        upload(id);
        mvc.perform(get("/events/{id}/audio/environment", id)).andExpect(jsonPath("$.status").value("SILENCE"))
                .andExpect(jsonPath("$.candidates").isEmpty()).andExpect(content().json("{\"failureCode\":null}"));
        assertEquals(EventStatus.AWAITING_CONFIRMATION, event.getStatus());
    }

    @Test void failedSttKeepsCommittedEnvironmentAndRetryDoesNotAnalyzeSuccessfulEnvironmentAgain() throws Exception {
        Long id = event(InitialConfirmation.DISTRESS_CONFIRMED).getId();
        TestTransaction.flagForCommit(); TestTransaction.end();
        when(client.transcribe(eq(id), anyLong(), any(), anyLong())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "test STT failure"));
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isBadGateway());
        mvc.perform(get("/events/{id}/audio/environment", id)).andExpect(jsonPath("$.status").value("ANALYZED"));
        when(client.transcribe(eq(id), anyLong(), any(), anyLong())).thenAnswer(call -> AiTestSupport.transcription(call.getArgument(1), 30000, "더 할래"));
        mvc.perform(post("/events/{id}/audio/retry", id)).andExpect(status().isOk());
        verify(analyzer, times(1)).analyze(eq(id), anyLong(), any(), anyLong());
        TestTransaction.start();
    }

    @Test void separateRuntimeFailuresRemainVisibleAfterGuardianTextCreatesSituation() throws Exception {
        Long id = event(InitialConfirmation.DISTRESS_CONFIRMED).getId();
        TestTransaction.flagForCommit(); TestTransaction.end();
        doThrow(new AiProcessingException(503, "AI_PROCESS_START_FAILED", "private runtime details"))
                .when(analyzer).analyze(eq(id), anyLong(), any(), anyLong());
        doThrow(new AiProcessingException(502, "STT_AUDIO_DECODE_FAILED", "private audio details"))
                .when(client).transcribe(eq(id), anyLong(), any(), anyLong());
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isBadGateway());
        mvc.perform(get("/events/{id}", id))
                .andExpect(jsonPath("$.incidentAudio.status").value("FAILED"))
                .andExpect(jsonPath("$.incidentAudio.stage").value("STT"))
                .andExpect(jsonPath("$.incidentAudio.failureCode").value("STT_AUDIO_DECODE_FAILED"))
                .andExpect(jsonPath("$.incidentAudio.environmentalAudio.failureCode").value("AI_PROCESS_START_FAILED"));
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"guardianContext\":\"장난감이 고장났어요\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.situation.title").value("상황 초안"))
                .andExpect(jsonPath("$.incidentAudio.failureCode").value("STT_AUDIO_DECODE_FAILED"));
        TestTransaction.start();
    }

    @Test void environmentalRetryReusesSttAndRefreshesHighlight() throws Exception {
        var event = event(InitialConfirmation.DISTRESS_CONFIRMED);
        Long id = event.getId();
        doReturn(EnvironmentalAudioValidation.failed("MODEL_UNAVAILABLE")).when(analyzer).analyze(eq(id), anyLong(), any(), anyLong());
        upload(id);
        Long oldId = event.getIncidentInput().getId();
        doAnswer(call -> AiTestSupport.environmental(call.getArgument(1), call.getArgument(3),
                EnvironmentalAudioValidation.sha256(call.getArgument(2)))).when(analyzer).analyze(eq(id), anyLong(), any(), anyLong());
        mvc.perform(post("/events/{id}/audio/environment/retry", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.status").value("FALLBACK_BEFORE_DETECTION"))
                .andExpect(jsonPath("$.situation").doesNotExist());
        assertNotEquals(oldId, event.getIncidentInput().getId());
        assertTrue(records.findById(oldId).orElseThrow().getEnvironmentalAudioJson().contains("MODEL_UNAVAILABLE"));
        verify(client, times(1)).transcribe(eq(id), anyLong(), any(), anyLong());
        mvc.perform(post("/events/{id}/audio/environment/retry", id)).andExpect(status().isConflict());
    }

    @Test void guardianAudioIsNotAnalyzedAsIncidentEnvironmentAndRagGetsIncidentAnalysis() throws Exception {
        var event = event(InitialConfirmation.DISTRESS_CONFIRMED);
        Long id = event.getId();
        upload(id);
        situations.supplementAudio(id, audio());
        verify(analyzer, times(1)).analyze(eq(id), anyLong(), any(), anyLong());
        verify(client).inferSituation(eq(id), any(), eq("더 할래"), argThat(value -> value.path("candidates").size() == 1));
        assertNull(event.getCurrentSituation().getEnvironmentalAudioJson());
        assertTrue(event.getCurrentSituation().getSituationInputJson().contains("Whistling"));
        situations.confirm(id, event.getCurrentSituation().getId(), true);
        var job = guidance.begin(id);
        assertEquals("Whistling", job.input().path("environmentalAudio").path("candidates").get(0).path("className").asString());
        guidance.fail(job.id(), "TEST_CANCEL");
    }

    @Test void initialPolicyBlocksEnvironmentAndRetryBeforeAnyProcessing() throws Exception {
        for (InitialConfirmation choice : new InitialConfirmation[]{null, InitialConfirmation.UNCERTAIN, InitialConfirmation.FALSE_ALARM}) {
            Long id = event(choice).getId();
            mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "0"))
                    .andExpect(status().isConflict());
            mvc.perform(post("/events/{id}/audio/environment/retry", id)).andExpect(status().isConflict());
        }
        verifyNoInteractions(analyzer, client);
    }

    @Test void getMissingAnalysisOrEventIs404AndDoesNotExecuteModels() throws Exception {
        Long id = event(InitialConfirmation.DISTRESS_CONFIRMED).getId();
        mvc.perform(get("/events/{id}/audio/environment", id)).andExpect(status().isNotFound());
        mvc.perform(get("/events/999999/audio/environment")).andExpect(status().isNotFound());
        verifyNoInteractions(analyzer, client);
    }

    @Test void llmCannotInventSoundOrCiteFailureAsObservedEnvironment() throws Exception {
        Long id = event(InitialConfirmation.DISTRESS_CONFIRMED).getId();
        upload(id);
        doReturn(AiTestSupport.situation("잘못된 후보", "Screaming", "ENVIRONMENTAL_AUDIO"))
                .when(client).inferSituation(eq(id), any(), eq("보호자 설명"), any());
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"보호자 설명\"}"))
                .andExpect(status().isBadGateway());
        assertNotNull(em.find(ObservationEvent.class, id).getIncidentInput().getTranscriptionJson());
        assertEquals(EventAiRecord.Status.FAILED, em.find(ObservationEvent.class, id).getLatestAiAttempt().getStatus());
    }

    @Test void unavailableEnvironmentStillAllowsGuardianSupplementAndSituationConfirmation() throws Exception {
        var event = event(InitialConfirmation.DISTRESS_CONFIRMED);
        Long id = event.getId();
        doReturn(EnvironmentalAudioValidation.failed("MODEL_UNAVAILABLE")).when(analyzer).analyze(eq(id), anyLong(), any(), anyLong());
        upload(id);
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"guardianContext\":\"장난감이 고장나서 더 놀 수 없었어요\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.incidentAudio.environmentalAudio.status").value("FAILED"))
                .andExpect(jsonPath("$.situation.situationInput.environmentalAudio.status").value("FAILED"));
        situations.confirm(id, event.getCurrentSituation().getId(), true);
        assertEquals(EventStatus.CONTEXT_CONFIRMED, event.getStatus());
        assertEquals(InitialConfirmation.DISTRESS_CONFIRMED, event.getInitialConfirmation());
        verify(analyzer, times(1)).analyze(eq(id), anyLong(), any(), anyLong());
    }
}
