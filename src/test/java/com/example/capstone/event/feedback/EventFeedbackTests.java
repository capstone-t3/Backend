package com.example.capstone.event.feedback;

import com.example.capstone.event.ai.AiTestSupport;

import com.example.capstone.child.entity.Child;
import com.example.capstone.event.controller.ObservationEventController;
import com.example.capstone.event.entity.EventOutcome;
import com.example.capstone.event.entity.EventStatus;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.feedback.controller.EventFeedbackController;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import com.example.capstone.event.feedback.repository.EventFeedbackRepository;
import com.example.capstone.event.feedback.service.*;
import com.example.capstone.event.service.ObservationEventService;
import com.example.capstone.session.entity.ObservationSession;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DataJpaTest
@Import({AiTestSupport.class, FeedbackStore.class, EventFeedbackService.class, FeedbackAudioFiles.class, ObservationEventService.class})
class EventFeedbackTests {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private FeedbackStore store;
    @Autowired
    private EventFeedbackService service;
    @Autowired
    private ObservationEventService eventService;
    @Autowired
    private EventFeedbackRepository feedbacks;
    @MockitoBean
    private FeedbackExtractor extractor;
    @Autowired
    private com.example.capstone.event.ai.service.EventAiClient speech;
    @Autowired
    private com.example.capstone.event.ai.service.EnvironmentalAudioAnalyzer environment;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        clearInvocations(environment);
        mvc = MockMvcBuilders.standaloneSetup(new EventFeedbackController(service, store),
                new ObservationEventController(eventService)).build();
    }

    @AfterEach
    void feedbackNeverAnalyzesIncidentEnvironment() {
        verifyNoInteractions(environment);
    }

    private ObservationEvent event() {
        Child child = Child.builder().nickname("test").build();
        entityManager.persist(child);
        ObservationSession session = ObservationSession.start(child);
        entityManager.persist(session);
        ObservationEvent event = ObservationEvent.detect(session, Instant.now());
        ReflectionTestUtils.setField(event, "status", EventStatus.GUIDANCE_READY);
        ReflectionTestUtils.setField(event, "summary", "기존 상황 요약");
        event.updateContext("보호자 상황 보완");
        entityManager.persist(event);
        return event;
    }

    private FeedbackExtractor.Result result(String text, String action, String responseQuote,
                                            EventOutcome outcome, String outcomeQuote, FeedbackInputType type) {
        return new FeedbackExtractor.Result(text, action, outcome, responseQuote, outcomeQuote, "test-model", type);
    }

    @Test
    void savesExtractedResponseAndOutcomeAndPreservesContextAndStatus() throws Exception {
        Long id = event().getId();
        String text = "조용한 방으로 옮겼더니 진정됐어요";
        when(extractor.extractText(id, text)).thenReturn(result(text, "조용한 방으로 이동", "방으로 옮겼더니",
                EventOutcome.EFFECTIVE, "진정됐어요", FeedbackInputType.TEXT));
        mvc.perform(post("/events/{id}/feedback", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"" + text + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/events/" + id + "/feedback"))
                .andExpect(jsonPath("$.eventId").value(id))
                .andExpect(jsonPath("$.actualResponse").value("조용한 방으로 이동"))
                .andExpect(jsonPath("$.outcome").value("EFFECTIVE"))
                .andExpect(jsonPath("$.transcript").value(text));
        entityManager.flush();
        entityManager.clear();
        mvc.perform(get("/events/{id}/feedback", id))
                .andExpect(jsonPath("$.outcomeEvidence").value("진정됐어요"))
                .andExpect(jsonPath("$.inputType").value("TEXT"));
        mvc.perform(get("/events/{id}", id))
                .andExpect(jsonPath("$.actualResponse").value("조용한 방으로 이동"))
                .andExpect(jsonPath("$.outcome").value("EFFECTIVE"))
                .andExpect(jsonPath("$.status").value("GUIDANCE_READY"))
                .andExpect(jsonPath("$.summary").value("기존 상황 요약"))
                .andExpect(jsonPath("$.guardianContext").value("보호자 상황 보완"));
    }

    @Test
    void savesAllFourOutcomesIncludingMissingEffectAsUnknown() throws Exception {
        String[] texts = {"진정됐어요", "해봤는데 달라진 게 없어요", "잘 모르겠어요", "아까 힘들어 보인 게 아니었어요"};
        EventOutcome[] outcomes = {EventOutcome.EFFECTIVE, EventOutcome.INEFFECTIVE, EventOutcome.UNKNOWN, EventOutcome.FALSE_ALARM};
        for (int i = 0; i < texts.length; i++) {
            Long id = event().getId();
            when(extractor.extractText(id, texts[i])).thenReturn(result(texts[i], null, null, outcomes[i],
                    outcomes[i] == EventOutcome.UNKNOWN ? null : texts[i], FeedbackInputType.TEXT));
            mvc.perform(post("/events/{id}/feedback", id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"text\":\"" + texts[i] + "\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.outcome").value(outcomes[i].name()))
                    .andExpect(content().json("{\"actualResponse\":null}"));
            entityManager.flush();
            entityManager.clear();
            assertEquals(outcomes[i], entityManager.find(ObservationEvent.class, id).getOutcome());
        }
        Long id = event().getId();
        String text = "조용한 방으로 옮겼어요";
        when(extractor.extractText(id, text)).thenReturn(result(text, "조용한 방으로 이동", text,
                EventOutcome.UNKNOWN, null, FeedbackInputType.TEXT));
        mvc.perform(post("/events/{id}/feedback", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"" + text + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.outcome").value("UNKNOWN"));
    }

    @Test
    void duplicateFeedbackIs409BeforeAnotherPaidExtraction() throws Exception {
        Long id = event().getId();
        long before = feedbacks.count();
        when(extractor.extractText(id, "진정됐어요")).thenReturn(result("진정됐어요", null, null,
                EventOutcome.EFFECTIVE, "진정됐어요", FeedbackInputType.TEXT));
        when(extractor.extractText(id, "잘 모르겠어요")).thenReturn(result("잘 모르겠어요", null, null,
                EventOutcome.UNKNOWN, null, FeedbackInputType.TEXT));
        for (String text : new String[] {"진정됐어요", "잘 모르겠어요"}) {
            mvc.perform(post("/events/{id}/feedback", id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"text\":\"" + text + "\"}"))
                    .andExpect(status().is(text.equals("진정됐어요") ? 201 : 409));
        }
        entityManager.flush();
        entityManager.clear();
        assertEquals(before + 1, feedbacks.count());
        verify(extractor, never()).extractText(id, "잘 모르겠어요");
        mvc.perform(get("/events/{id}/feedback", id)).andExpect(jsonPath("$.outcome").value("EFFECTIVE"));
        mvc.perform(get("/events/{id}", id)).andExpect(jsonPath("$.outcome").value("EFFECTIVE"));
    }

    @Test
    void processesAudioOutsideDatabaseTransactionAndCleansTemporaryRecording() throws Exception {
        Long id = event().getId();
        TestTransaction.flagForCommit();
        TestTransaction.end();
        AtomicReference<Path> recording = new AtomicReference<>();
        when(speech.transcribe(eq(id), isNull(), any(), eq(0L))).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            Path path = invocation.getArgument(2);
            recording.set(path);
            assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(path));
            assertEquals("recording.wav", path.getFileName().toString());
            return AiTestSupport.transcription(null, 0, "방으로 옮겼더니 진정됐어요");
        });
        when(extractor.extractText(id, "방으로 옮겼더니 진정됐어요")).thenReturn(result("방으로 옮겼더니 진정됐어요", "조용한 방으로 이동", "방으로 옮겼더니",
                EventOutcome.EFFECTIVE, "진정됐어요", FeedbackInputType.TEXT));
        mvc.perform(multipart("/events/{id}/feedback", id).file(
                        new MockMultipartFile("file", "../../watch.wav", "audio/wav", new byte[] {1, 2, 3})))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.inputType").value("AUDIO"));
        assertFalse(Files.exists(recording.get()));
        TestTransaction.start();
        assertEquals(EventOutcome.EFFECTIVE, feedbacks.findFirstByEvent_IdOrderByIdDesc(id).orElseThrow().getOutcome());
    }

    @Test
    void missingEventReturns404BeforeCallingExtractor() throws Exception {
        mvc.perform(post("/events/999999/feedback").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"진정됐어요\"}"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(extractor);
        mvc.perform(get("/events/999999/feedback")).andExpect(status().isNotFound());
    }

    @Test
    void invalidTextAndAudioDoNotCallExtractor() throws Exception {
        Long id = event().getId();
        for (String body : new String[] {"", "{}", "{\"text\":null}", "{\"text\":\" \"}",
                "{\"text\":\"" + "가".repeat(5001) + "\"}"}) {
            mvc.perform(post("/events/{id}/feedback", id).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(multipart("/events/{id}/feedback", id)).andExpect(status().isBadRequest());
        mvc.perform(multipart("/events/{id}/feedback", id)
                        .file(new MockMultipartFile("file", "test.wav", "audio/wav", new byte[0])))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/events/{id}/feedback", id)
                        .file(new MockMultipartFile("file", "test.txt", "text/plain", new byte[] {1})))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(multipart("/events/{id}/feedback", id)
                        .file(new MockMultipartFile("file", "test.wav", "audio/wav", new byte[25_000_000])))
                .andExpect(status().is(413));
        verifyNoInteractions(extractor);
    }

    @Test
    void extractionFailureDoesNotSaveFeedbackOrChangeEvent() throws Exception {
        ObservationEvent event = event();
        event.recordFeedback("기존 실제 대응", EventOutcome.INEFFECTIVE);
        Long id = event.getId();
        long before = feedbacks.count();
        when(extractor.extractText(id, "진정됐어요"))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "추출 실패"));
        mvc.perform(post("/events/{id}/feedback", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"진정됐어요\"}"))
                .andExpect(status().isBadGateway());
        entityManager.flush();
        entityManager.clear();
        assertEquals(before, feedbacks.count());
        assertEquals("기존 실제 대응", entityManager.find(ObservationEvent.class, id).getActualResponse());
        assertEquals(EventOutcome.INEFFECTIVE, entityManager.find(ObservationEvent.class, id).getOutcome());
    }

    @Test
    void latestFeedbackDoesNotReturnAnotherEventsObservation() throws Exception {
        Long first = event().getId();
        Long second = event().getId();
        when(extractor.extractText(first, "진정됐어요")).thenReturn(result("진정됐어요", null, null,
                EventOutcome.EFFECTIVE, "진정됐어요", FeedbackInputType.TEXT));
        mvc.perform(post("/events/{id}/feedback", first).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"진정됐어요\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/events/{id}/feedback", second)).andExpect(status().isNotFound());
    }
}
