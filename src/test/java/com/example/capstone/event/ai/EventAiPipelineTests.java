package com.example.capstone.event.ai;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.ai.controller.EventAudioController;
import com.example.capstone.event.ai.entity.EventAiRecord;
import com.example.capstone.event.ai.repository.EventAiRecordRepository;
import com.example.capstone.event.ai.service.*;
import com.example.capstone.event.controller.ObservationEventController;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, ObservationEventService.class, EventGuidanceService.class})
class EventAiPipelineTests {
    @Autowired IncidentHighlightSelector highlights;
    @TempDir static Path directory;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.ai.audio-directory", () -> directory.toString());
    }
    @Autowired private EntityManager entityManager;
    @Autowired private ObservationEventService events;
    @Autowired private SituationService situations;
    @Autowired private EventAiClient client;
    @Autowired private EventGuidanceService guidance;
    @Autowired private EventGuidanceRepository guidances;
    @Autowired private EventAiRecordRepository records;
    @Autowired private EventAiStore store;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(client);
        AiTestSupport.environmentalSituationBridge(client);
        when(client.transcribe(anyLong(), nullable(Long.class), any(), anyLong())).thenAnswer(call ->
                AiTestSupport.transcription(call.getArgument(1), call.getArgument(3), call.getArgument(1) == null ? "장난감이 고장났어요" : "더 할래"));
        when(client.inferSituation(anyLong(), nullable(JsonNode.class), nullable(String.class))).thenAnswer(call -> {
            String guardian = call.getArgument(2);
            JsonNode incident = call.getArgument(1);
            return AiTestSupport.situation(guardian == null ? "놀이 중 발화 상황" : "보호자 설명 반영",
                    guardian == null ? incident == null ? "" : incident.path("text").asString() : guardian,
                    guardian == null ? "INCIDENT_TRANSCRIPT" : "GUARDIAN_DESCRIPTION");
        });
        mvc = MockMvcBuilders.standaloneSetup(new EventAudioController(situations, events),
                new ObservationEventController(events), new EventGuidanceController(guidance)).build();
    }

    private ObservationEvent event() {
        Child child = Child.builder().nickname("하늘").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.now());
        event.confirmInitially(com.example.capstone.event.entity.InitialConfirmation.DISTRESS_CONFIRMED);
        entityManager.persist(event);
        return event;
    }
    private MockMultipartFile audio() { return new MockMultipartFile("file", "../../watch.wav", "audio/wav", new byte[] {1, 2, 3}); }
    @Test
    void initialDecisionGatesAnalysisRetryConfirmationAndGuidanceWithoutAiCalls() throws Exception {
        for (var choice : new com.example.capstone.event.entity.InitialConfirmation[] {
                null, com.example.capstone.event.entity.InitialConfirmation.UNCERTAIN,
                com.example.capstone.event.entity.InitialConfirmation.FALSE_ALARM}) {
            ObservationEvent event = event();
            org.springframework.test.util.ReflectionTestUtils.setField(event, "initialConfirmation", choice);
            Long id = event.getId();
            mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "0"))
                    .andExpect(status().isConflict());
            mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"guardianContext\":\"상황 설명\"}")).andExpect(status().isConflict());
            mvc.perform(multipart("/events/{id}/context", id).file(audio()).with(request -> { request.setMethod("PATCH"); return request; }))
                    .andExpect(status().isConflict());
            mvc.perform(post("/events/{id}/audio/retry", id)).andExpect(status().isConflict());
            mvc.perform(post("/events/{id}/context/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"situationId\":1,\"matches\":true}")).andExpect(status().isConflict());
            mvc.perform(get("/events/{id}/guidance", id)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(choice == com.example.capstone.event.entity.InitialConfirmation.FALSE_ALARM ? "WITHHELD" : "PENDING"))
                    .andExpect(jsonPath("$.candidates").isEmpty());
            assertThrows(ResponseStatusException.class, () -> EventGuidance.withheld(event, "테스트"));
            assertNull(event.getLatestAiAttempt());
        }
        verifyNoInteractions(client);
    }

    private void upload(Long id) throws Exception {
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isCreated());
    }

    @Test
    void skipGuardianExplanationCreatesUnconfirmedDraftAndRefreshesIncidentHighlight() throws Exception {
        Long id = event().getId();
        upload(id);
        doReturn(AiTestSupport.situation("녹음 기반 초안", "더 할래", "INCIDENT_TRANSCRIPT"))
                .when(client).inferSituation(eq(id), any(), isNull());
        var refreshed = (tools.jackson.databind.node.ObjectNode) AiTestSupport.highlight(30000);
        refreshed.put("status", "OK");
        doReturn(refreshed).when(highlights).select(
                argThat(job -> job != null && job.eventId().equals(id)), any());
        mvc.perform(post("/events/{id}/audio/situation", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.situation.confirmation").value("PENDING"))
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.status").value("OK"));
        mvc.perform(post("/events/{id}/audio/highlight/refresh", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audioHighlight.status").value("OK"));
        verify(client, times(1)).inferSituation(eq(id), any(), isNull());
    }

    @Test
    void incidentUploadReturnsHighlightAndPreservesTimestampAndUnknownSpeaker() throws Exception {
        ObservationEvent event = event();
        Long id = event.getId();
        Long sessionId = event.getSession().getId();
        TestTransaction.flagForCommit();
        TestTransaction.end();
        when(client.transcribe(eq(id), eq(sessionId), any(), eq(30000L))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(call.getArgument(2)));
            return AiTestSupport.transcription(sessionId, 30000, "더 할래");
        });
        upload(id);
        mvc.perform(get("/events/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").doesNotExist())
                .andExpect(jsonPath("$.situation").doesNotExist())
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.highlight.startOffsetMs").value(30000))
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.highlight.reasons[0].type").value("BEFORE_DETECTION"))
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.listeningPrompt").isNotEmpty())
                .andExpect(jsonPath("$.incidentAudio.transcription.sessionId").value(sessionId.toString()))
                .andExpect(jsonPath("$.incidentAudio.transcription.segments[0].startOffsetMs").value(30000))
                .andExpect(jsonPath("$.incidentAudio.transcription.segments[0].speaker").value("UNKNOWN"))
                .andExpect(jsonPath("$.incidentAudio.storedFilename").doesNotExist());
        verify(client, never()).inferSituation(anyLong(), any(), any(), any());
        TestTransaction.start();
    }

    @Test
    void guardianSummarySeparatesLegacyTechnicalAnalysisAndCorrection() throws Exception {
        Long id = event().getId();
        String guardian = "안내 방송이 나와서 귀를 막았어요";
        var raw = (tools.jackson.databind.node.ObjectNode) AiTestSupport.situation(
                "실랑이", guardian, "GUARDIAN_DESCRIPTION");
        raw.put("detail", "UNKNOWN 30000ms YAMNet");
        raw.put("uncertainty", "누가 말했는지는 확인하기 어렵습니다.");
        raw.put("confirmationQuestion", "방송 직전에 무슨 일이 있었나요?");
        doReturn(raw).when(client).inferSituation(eq(id), any(), eq(guardian));
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content(AiTestSupport.JSON.createObjectNode().put("guardianContext", guardian).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value("녹음에서 확인한 내용"))
                .andExpect(jsonPath("$.situation.detail").value("녹음에서 오간 말이나 행동을 다시 확인해 주세요."))
                .andExpect(jsonPath("$.situation.guardianSummary.confirmationQuestion").value("방송 직전에 무슨 일이 있었나요?"))
                .andExpect(jsonPath("$.situation.guardianSummary.uncertainty").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.situation.aiResult.uncertainty").value("누가 말했는지는 확인하기 어렵습니다."))
                .andExpect(jsonPath("$.situation.aiResult.detail").value("UNKNOWN 30000ms YAMNet"))
                .andExpect(jsonPath("$.guardianContext").value(guardian));
    }

    @Test
    void highlightFailurePreservesCommittedStt() throws Exception {
        Long id = event().getId();
        TestTransaction.flagForCommit(); TestTransaction.end();
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "failure"))
                .when(highlights).select(argThat(job -> job != null && job.eventId().equals(id)));
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isBadGateway());
        mvc.perform(get("/events/{id}", id))
                .andExpect(jsonPath("$.incidentAudio.transcript").value("더 할래"))
                .andExpect(jsonPath("$.aiProcessing.status").value("FAILED"))
                .andExpect(jsonPath("$.aiProcessing.stage").value("HIGHLIGHT"))
                .andExpect(content().json("{\"situation\":null,\"outcome\":null}"));
        TestTransaction.start();
    }

    @Test
    void sttFailureDoesNotCallLlmOrSaveFakeTranscription() throws Exception {
        Long id = event().getId();
        when(client.transcribe(eq(id), any(), any(), anyLong())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "failure"));
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isBadGateway());
        mvc.perform(get("/events/{id}/audio", id))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.stage").value("STT"))
                .andExpect(content().json("{\"transcription\":null}"));
        verify(client, never()).inferSituation(anyLong(), any(), any());
    }

    @Test
    void explicitRetryReusesSavedSttAndPreservesFailedAttempt() throws Exception {
        Long id = event().getId();
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "failure"))
                .doReturn(AiTestSupport.highlight(30000))
                .when(highlights).select(argThat(job -> job != null && job.eventId().equals(id)));
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isBadGateway());
        Long failed = entityManager.find(ObservationEvent.class, id).getIncidentInput().getId();
        mvc.perform(post("/events/{id}/audio/retry", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.status").value("FALLBACK_BEFORE_DETECTION"));
        verify(client, times(1)).transcribe(eq(id), any(), any(), anyLong());
        assertEquals(EventAiRecord.Status.FAILED, records.findById(failed).orElseThrow().getStatus());
        mvc.perform(post("/events/{id}/audio/retry", id)).andExpect(status().isConflict());
    }

    @Test
    void unsupportedLlmQuoteIsRejected() throws Exception {
        Long id = event().getId();
        upload(id);
        when(client.inferSituation(eq(id), any(), eq("보호자 설명"))).thenReturn(AiTestSupport.situation("추정", "원문에 없는 발화", "INCIDENT_TRANSCRIPT"));
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"보호자 설명\"}"))
                .andExpect(status().isBadGateway());
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.aiProcessing.status").value("FAILED"));
    }

    @Test
    void latestGuardianTextRevisesSituationAndOldConfirmationCannotConfirmNewRevision() throws Exception {
        Long id = event().getId();
        upload(id);
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"놀이 중이었어요\"}")).andExpect(status().isOk());
        Long first = entityManager.find(ObservationEvent.class, id).getCurrentSituation().getId();
        mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmation\":\"DISTRESS_CONFIRMED\"}"))
                .andExpect(jsonPath("$.situation.confirmation").value("PENDING"));
        mvc.perform(post("/events/{id}/context/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"situationId\":" + first + ",\"matches\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONTEXT_CONFIRMED"));
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"장난감이 고장났어요\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary").value("보호자 설명 반영"))
                .andExpect(jsonPath("$.situation.inputKind").value("GUARDIAN_TEXT"))
                .andExpect(jsonPath("$.situation.confirmation").value("PENDING"));
        mvc.perform(post("/events/{id}/context/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"situationId\":" + first + ",\"matches\":true}"))
                .andExpect(status().isConflict());
        assertEquals(EventAiRecord.Match.MATCHED, records.findById(first).orElseThrow().getConfirmation());
        mvc.perform(get("/events/{id}/guidance", id)).andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void correctedDraftIsHiddenDuringProcessingAndAfterFailure() throws Exception {
        Long id = event().getId();
        upload(id);
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"놀이가 끝났어요\"}")).andExpect(status().isOk());
        Long previous = entityManager.find(ObservationEvent.class, id).getCurrentSituation().getId();
        var processing = store.begin(id, com.example.capstone.event.ai.entity.AiInputKind.GUARDIAN_TEXT,
                "안내 방송이 나온 부분을 반영해 주세요", null, null);
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.situation").doesNotExist());
        store.fail(processing.id(), "TEST_FAILURE");
        mvc.perform(get("/events/{id}", id))
                .andExpect(jsonPath("$.situation").doesNotExist())
                .andExpect(jsonPath("$.aiProcessing.status").value("FAILED"));
        assertTrue(records.findById(previous).isPresent());
    }

    @Test
    void guardianAudioUsesItsOwnTimelineAndDoesNotReplaceIncidentRecording() throws Exception {
        Long id = event().getId();
        upload(id);
        AtomicReference<Path> supplementary = new AtomicReference<>();
        when(client.transcribe(eq(id), isNull(), any(), eq(0L))).thenAnswer(call -> {
            supplementary.set(call.getArgument(2));
            return AiTestSupport.transcription(null, 0, " 장난감이 고장났어요 ");
        });
        mvc.perform(multipart("/events/{id}/context", id).file(audio()).with(request -> { request.setMethod("PATCH"); return request; }))
                .andExpect(status().isOk()).andExpect(jsonPath("$.situation.inputKind").value("GUARDIAN_AUDIO"))
                .andExpect(jsonPath("$.situation.transcription.timebase").value("RECORDING_RELATIVE"))
                .andExpect(jsonPath("$.incidentAudio.transcription.clipStartOffsetMs").value(30000))
                .andExpect(jsonPath("$.guardianContext").value(" 장난감이 고장났어요 "));
        assertFalse(Files.exists(supplementary.get()));
    }

    @Test
    void insufficientSituationIsACompletedEstimateAndRequiresSupplementBeforeConfirmation() throws Exception {
        Long id = event().getId();
        upload(id);
        when(client.inferSituation(eq(id), any(), eq("모르겠어요"))).thenReturn(AiTestSupport.situation("정보 부족", "", "INCIDENT_TRANSCRIPT"));
        mvc.perform(patch("/events/{id}/context", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guardianContext\":\"모르겠어요\"}")).andExpect(status().isOk());
        Long situationId = entityManager.find(ObservationEvent.class, id).getCurrentSituation().getId();
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.situation.status").value("COMPLETED"))
                .andExpect(jsonPath("$.situation.insufficientInformation").value(true));
        mvc.perform(post("/events/{id}/context/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"situationId\":" + situationId + ",\"matches\":true}"))
                .andExpect(status().isConflict());
    }

    @Test
    void duplicateAndInvalidUploadsDoNotRepeatPaidCalls() throws Exception {
        Long id = event().getId();
        upload(id);
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "30000"))
                .andExpect(status().isConflict());
        verify(client, times(1)).transcribe(eq(id), any(), any(), anyLong());
        mvc.perform(multipart("/events/{id}/audio", id).file(audio()).param("clipStartOffsetMs", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/events/999999/audio").file(audio()).param("clipStartOffsetMs", "0"))
                .andExpect(status().isNotFound());
    }

    @Test
    void detailShowsPersistedGuidanceSnapshotWithoutRegeneration() throws Exception {
        ObservationEvent event = event();
        guidances.save(EventGuidance.ready(event, List.of(new GuidanceCandidate("저장한 후보", "저장한 설명", List.of(
                new GuidanceSource("테스트 출처", "https://example.org/reference", "테스트 구간"))))));
        Long id = event.getId();
        upload(id);
        entityManager.flush(); entityManager.clear();
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.guidance.candidates[0].title").value("저장한 후보"));
        mvc.perform(get("/events/{id}/guidance", id)).andExpect(jsonPath("$.status").value("PENDING"));
        verify(client, never()).inferSituation(eq(id), any(), any());
    }
}
