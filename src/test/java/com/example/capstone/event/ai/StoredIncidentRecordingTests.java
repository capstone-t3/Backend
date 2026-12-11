package com.example.capstone.event.ai;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.ai.controller.EventAudioController;
import com.example.capstone.event.ai.dto.IncidentRecordingRequest;
import com.example.capstone.event.ai.entity.EventAiRecord;
import com.example.capstone.event.ai.repository.EventAiRecordRepository;
import com.example.capstone.event.ai.service.*;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.*;
import com.example.capstone.event.service.ObservationEventService;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import java.nio.file.*;
import java.time.Instant;
import java.util.concurrent.*;

import static com.example.capstone.event.ai.AiTestSupport.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, ObservationEventService.class})
class StoredIncidentRecordingTests {
    @TempDir static Path directory;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.ai.audio-directory", () -> directory.toString());
    }
    private static final Instant START = Instant.parse("2026-11-10T03:00:00Z");
    @Autowired EntityManager em;
    @Autowired ObservationEventService events;
    @Autowired SituationService situations;
    @Autowired EventAiStore store;
    @Autowired EventAiRecordRepository records;
    @Autowired EnvironmentalAudioAnalyzer environment;
    @Autowired EventAiClient client;
    MockMvc mvc;
    IncidentRecordingWorker worker;

    @BeforeEach void setup() {
        reset(client, environment);
        AiTestSupport.environmentalSituationBridge(client);
        when(client.transcribe(anyLong(), nullable(Long.class), any(), anyLong())).thenAnswer(call ->
                AiTestSupport.transcription(call.getArgument(1), call.getArgument(3), "더 할래"));
        when(client.inferSituation(anyLong(), nullable(JsonNode.class), nullable(String.class))).thenAnswer(call ->
                AiTestSupport.situation("상황 초안", "더 할래", "INCIDENT_TRANSCRIPT"));
        when(environment.analyze(anyLong(), anyLong(), any(), anyLong())).thenAnswer(call ->
                AiTestSupport.environmental(call.getArgument(1), call.getArgument(3), EnvironmentalAudioValidation.sha256(call.getArgument(2))));
        mvc = MockMvcBuilders.standaloneSetup(new EventAudioController(situations, events), new ObservationEventController(events)).build();
        worker = new IncidentRecordingWorker(store, situations);
    }

    ObservationEvent event(long detectionSeconds) {
        Child child = Child.builder().nickname("테스트").build();
        em.persist(child);
        ObservationSession session = ObservationSession.start(child);
        ReflectionTestUtils.setField(session, "startedAt", START);
        em.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, START.plusSeconds(detectionSeconds));
        em.persist(event);
        return event;
    }
    IncidentRecordingRequest metadata(ObservationEvent event) {
        return new IncidentRecordingRequest(event.getSession().getId(), event.getDetectedAt().minusSeconds(300), event.getDetectedAt());
    }
    MockMultipartFile audio(byte... bytes) { return new MockMultipartFile("file", "watch.webm", "audio/webm", bytes); }
    MockMultipartFile part(Object metadata) {
        return new MockMultipartFile("metadata", "metadata.json", MediaType.APPLICATION_JSON_VALUE, JSON.writeValueAsBytes(metadata));
    }
    void upload(ObservationEvent event) throws Exception {
        mvc.perform(multipart("/events/{id}/audio/recordings", event.getId()).file(audio((byte)1,(byte)2,(byte)3)).file(part(metadata(event))))
                .andExpect(status().isAccepted());
    }
    void confirm(Long id, String choice) throws Exception {
        mvc.perform(post("/events/{id}/confirmation", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"confirmation\":\"" + choice + "\"}")).andExpect(status().isOk());
    }

    @Test void storesBeforeConfirmationWithoutExecutingAnyModelOrChangingProcessingState() throws Exception {
        ObservationEvent event = event(420);
        upload(event);
        mvc.perform(get("/events/{id}", event.getId()))
                .andExpect(jsonPath("$.status").value("DETECTED"))
                .andExpect(jsonPath("$.incidentAudio.status").value("WAITING_CONFIRMATION"))
                .andExpect(jsonPath("$.incidentAudio.clipStartOffsetMs").value(120000))
                .andExpect(jsonPath("$.incidentAudio.recordingStartedAt").value("2026-11-10T03:02:00Z"))
                .andExpect(jsonPath("$.incidentAudio.recordingEndedAt").value("2026-11-10T03:07:00Z"))
                .andExpect(jsonPath("$.incidentAudio.uploadedAt").isNotEmpty())
                .andExpect(jsonPath("$.incidentAudio.processingStartedAt").doesNotExist())
                .andExpect(jsonPath("$.incidentAudio.declaredWindowComplete").value(true));
        worker.processNext();
        assertNull(event.getLatestAiAttempt());
        assertEquals(0, event.contextVersion());
        verifyNoInteractions(client, environment);
    }

    @Test void committedConfirmationQueuesAndWorkerRunsExistingPipelineExactlyOnceOutsideTransaction() throws Exception {
        ObservationEvent event = event(420);
        Long id = event.getId();
        upload(event);
        Long recordingId = event.getIncidentInput().getId();
        confirm(id, "DISTRESS_CONFIRMED");
        assertEquals(EventAiRecord.Status.QUEUED, event.getIncidentInput().getStatus());
        verifyNoInteractions(client, environment);
        TestTransaction.flagForCommit(); TestTransaction.end();
        CountDownLatch sttStarted = new CountDownLatch(1);
        CountDownLatch yamnetStarted = new CountDownLatch(1);
        doAnswer(call -> {
            sttStarted.countDown();
            assertTrue(yamnetStarted.await(3, TimeUnit.SECONDS), "YAMNet must start while STT is running");
            return AiTestSupport.transcription(call.getArgument(1), call.getArgument(3), "더 할래");
        }).when(client).transcribe(eq(id), anyLong(), any(), anyLong());
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            yamnetStarted.countDown();
            assertTrue(sttStarted.await(3, TimeUnit.SECONDS), "STT must start while YAMNet is running");
            return AiTestSupport.environmental(call.getArgument(1), call.getArgument(3), EnvironmentalAudioValidation.sha256(call.getArgument(2)));
        }).when(environment).analyze(eq(id), anyLong(), any(), anyLong());
        worker.processNext();
        worker.processNext();
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.incidentAudio.status").value("COMPLETED"))
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.highlight.startOffsetMs").value(120000))
                .andExpect(jsonPath("$.incidentAudio.audioHighlight.highlight.reasons[0].type").value("BEFORE_DETECTION"))
                .andExpect(jsonPath("$.situation").doesNotExist())
                .andExpect(jsonPath("$.incidentAudio.processingStartedAt").isNotEmpty())
                .andExpect(jsonPath("$.status").value("AWAITING_CONFIRMATION"));
        verify(environment, times(1)).analyze(eq(id), anyLong(), any(), eq(120000L));
        verify(client, times(1)).transcribe(eq(id), anyLong(), any(), eq(120000L));
        verify(client, never()).inferSituation(anyLong(), any(), any(), any());
        assertTrue(store.claimQueuedRecording(recordingId).isEmpty());
        TestTransaction.start();
    }

    @Test void automaticDraftClaimCannotDuplicateOrReplaceGuardianCorrection() throws Exception {
        ObservationEvent event = event(420);
        Long id = event.getId();
        upload(event);
        confirm(id, "DISTRESS_CONFIRMED");
        TestTransaction.flagForCommit(); TestTransaction.end();
        worker.processNext();

        var draft = store.beginAutomaticDraft(id).orElseThrow();
        assertTrue(store.beginAutomaticDraft(id).isEmpty());
        store.fail(draft.id(), "AI_PROCESS_FAILED");
        situations.supplementText(id, "정리 방송이 나온 뒤 귀를 막았어요");
        assertTrue(store.beginAutomaticDraft(id).isEmpty());
        verify(client, times(1)).inferSituation(eq(id), any(), eq("정리 방송이 나온 뒤 귀를 막았어요"), any());
        TestTransaction.start();
    }

    @Test void uploadAfterConfirmationAlsoQueuesWithoutImmediateAnalysis() throws Exception {
        ObservationEvent event = event(420);
        confirm(event.getId(), "DISTRESS_CONFIRMED");
        upload(event);
        assertEquals(EventAiRecord.Status.QUEUED, event.getIncidentInput().getStatus());
        verifyNoInteractions(client, environment);
    }

    @Test void falseAlarmSkipsAndUncertainWaitsUntilExplicitResolution() throws Exception {
        ObservationEvent falseAlarm = event(420);
        upload(falseAlarm);
        confirm(falseAlarm.getId(), "FALSE_ALARM");
        assertEquals(EventAiRecord.Status.SKIPPED, falseAlarm.getIncidentInput().getStatus());
        assertNull(falseAlarm.getIncidentInput().getFailureCode());
        ObservationEvent uncertain = event(420);
        upload(uncertain);
        confirm(uncertain.getId(), "UNCERTAIN");
        worker.processNext();
        assertEquals(EventAiRecord.Status.WAITING_CONFIRMATION, uncertain.getIncidentInput().getStatus());
        verifyNoInteractions(client, environment);
        confirm(uncertain.getId(), "DISTRESS_CONFIRMED");
        assertEquals(EventAiRecord.Status.QUEUED, uncertain.getIncidentInput().getStatus());
    }

    @Test void falseAlarmBeforeUploadStoresAsSkippedAndNeverAnalyzes() throws Exception {
        ObservationEvent event = event(420);
        confirm(event.getId(), "FALSE_ALARM");
        upload(event);
        worker.processNext();
        assertEquals(EventAiRecord.Status.SKIPPED, event.getIncidentInput().getStatus());
        verifyNoInteractions(client, environment);
    }

    @Test void identicalRetransmissionIsIdempotentAndDifferentRecordingIs409() throws Exception {
        ObservationEvent event = event(420);
        long beforeRecords = records.count();
        long beforeFiles;
        try (var files = Files.list(directory)) { beforeFiles = files.count(); }
        upload(event);
        Long recording = event.getIncidentInput().getId();
        upload(event);
        assertEquals(recording, event.getIncidentInput().getId());
        mvc.perform(multipart("/events/{id}/audio/recordings", event.getId()).file(audio((byte)9)).file(part(metadata(event))))
                .andExpect(status().isConflict());
        assertEquals(beforeRecords + 1, records.count());
        try (var files = Files.list(directory)) { assertEquals(beforeFiles + 1, files.count()); }
        verifyNoInteractions(client, environment);
    }

    @Test void wrongSessionFutureAudioOlderThanFiveMinutesAndInvalidTimesAre400() throws Exception {
        ObservationEvent event = event(420);
        long before = records.count();
        Instant detected = event.getDetectedAt();
        for (IncidentRecordingRequest metadata : new IncidentRecordingRequest[]{
                new IncidentRecordingRequest(event.getSession().getId()+1000, detected.minusSeconds(300), detected),
                new IncidentRecordingRequest(event.getSession().getId(), detected.minusSeconds(301), detected),
                new IncidentRecordingRequest(event.getSession().getId(), detected.minusSeconds(299), detected.plusSeconds(1)),
                new IncidentRecordingRequest(event.getSession().getId(), detected, detected),
                new IncidentRecordingRequest(event.getSession().getId(), START.minusSeconds(1), START),
                new IncidentRecordingRequest(null, detected.minusSeconds(300), detected)}) {
            mvc.perform(multipart("/events/{id}/audio/recordings", event.getId()).file(audio((byte)1)).file(part(metadata)))
                    .andExpect(status().isBadRequest());
        }
        assertNull(event.getIncidentInput());
        assertEquals(before, records.count());
        verifyNoInteractions(client, environment);
    }

    @Test void initialSessionAndMissingLeadingAudioKeepRealDurationWithoutPadding() throws Exception {
        ObservationEvent early = event(90);
        mvc.perform(multipart("/events/{id}/audio/recordings", early.getId()).file(audio((byte)1))
                .file(part(new IncidentRecordingRequest(early.getSession().getId(), START, early.getDetectedAt()))))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.incidentAudio.clipStartOffsetMs").value(0))
                .andExpect(jsonPath("$.incidentAudio.declaredWindowComplete").value(true));
        ObservationEvent partial = event(420);
        mvc.perform(multipart("/events/{id}/audio/recordings", partial.getId()).file(audio((byte)1))
                .file(part(new IncidentRecordingRequest(partial.getSession().getId(), START.plusSeconds(150), partial.getDetectedAt()))))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.incidentAudio.declaredWindowComplete").value(false))
                .andExpect(jsonPath("$.incidentAudio.clipStartOffsetMs").value(150000));
    }

    @Test void twoWorkersCanOnlyClaimTheSameRecordingOnce() throws Exception {
        ObservationEvent event = event(420);
        upload(event);
        confirm(event.getId(), "DISTRESS_CONFIRMED");
        Long recording = event.getIncidentInput().getId();
        TestTransaction.flagForCommit(); TestTransaction.end();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Boolean> claim = () -> { start.await(); return store.claimQueuedRecording(recording).isPresent(); };
            Future<Boolean> first = executor.submit(claim), second = executor.submit(claim);
            start.countDown();
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            store.fail(recording, "TEST_CANCEL");
        } finally { executor.shutdownNow(); TestTransaction.start(); }
        verifyNoInteractions(client, environment);
    }

    @Test void workerFailureIsPersistedAndIsNotAutomaticallyRepeated() throws Exception {
        ObservationEvent event = event(420);
        Long id = event.getId();
        upload(event);
        Instant uploadedAt = event.getIncidentInput().getUploadedAt();
        confirm(id, "DISTRESS_CONFIRMED");
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "test STT failure"))
                .when(client).transcribe(eq(id), anyLong(), any(), anyLong());
        worker.processNext();
        worker.processNext();
        assertEquals(EventAiRecord.Status.FAILED, event.getIncidentInput().getStatus());
        assertEquals("HTTP_502", event.getIncidentInput().getFailureCode());
        assertNotNull(event.getIncidentInput().getEnvironmentalAudioJson());
        assertNull(event.getOutcome());
        verify(client, times(1)).transcribe(eq(id), anyLong(), any(), anyLong());
        doAnswer(call -> AiTestSupport.transcription(call.getArgument(1), call.getArgument(3), "더 할래"))
                .when(client).transcribe(eq(id), anyLong(), any(), anyLong());
        situations.retryIncident(id);
        assertEquals(uploadedAt, event.getIncidentInput().getUploadedAt());
        assertEquals(metadata(event).recordingStartedAt(), event.getIncidentInput().getRecordingStartedAt());
    }

    @Test void legacyImmediateUploadStillRequiresConfirmationAndPendingRecordingCannotBeRetriedAsFailedEnvironment() throws Exception {
        ObservationEvent event = event(420);
        mvc.perform(multipart("/events/{id}/audio", event.getId()).file(audio((byte)1)).param("clipStartOffsetMs", "0"))
                .andExpect(status().isConflict());
        upload(event);
        confirm(event.getId(), "DISTRESS_CONFIRMED");
        mvc.perform(post("/events/{id}/audio/environment/retry", event.getId())).andExpect(status().isConflict());
        verifyNoInteractions(client, environment);
    }

    @Test void missingEventMetadataEmptyAndUnsupportedFileFollowExistingErrors() throws Exception {
        ObservationEvent event = event(420);
        mvc.perform(multipart("/events/999999/audio/recordings").file(audio((byte)1)).file(part(metadata(event))))
                .andExpect(status().isNotFound());
        mvc.perform(multipart("/events/{id}/audio/recordings", event.getId()).file(audio((byte)1)))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/events/{id}/audio/recordings", event.getId()).file(audio()).file(part(metadata(event))))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/events/{id}/audio/recordings", event.getId())
                .file(new MockMultipartFile("file", "file.txt", "text/plain", new byte[]{1})).file(part(metadata(event))))
                .andExpect(status().isUnsupportedMediaType());
    }
}
