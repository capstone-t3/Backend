package com.example.capstone.session;

import com.example.capstone.child.entity.Child;
import com.example.capstone.child.repository.ChildRepository;
import com.example.capstone.session.controller.SessionStatusController;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import com.example.capstone.session.repository.ObservationSessionRepository;
import com.example.capstone.session.service.ObservationSessionService;
import com.example.capstone.session.telemetry.service.SessionTelemetryService;
import com.example.capstone.session.telemetry.dto.SignalReceptionResponse;
import com.example.capstone.session.telemetry.dto.AnalysisStatusResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SessionStatusTests {

    private final ChildRepository children = mock(ChildRepository.class);
    private final ObservationSessionRepository sessions = mock(ObservationSessionRepository.class);
    private final SessionTelemetryService telemetry = mock(SessionTelemetryService.class);
    private final ObservationSessionService service = new ObservationSessionService(children, sessions, telemetry);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SessionStatusController(service)).build();

    private ObservationSession session() {
        Child child = Child.builder().nickname("test").build();
        ReflectionTestUtils.setField(child, "id", 2L);
        ObservationSession session = ObservationSession.start(child);
        ReflectionTestUtils.setField(session, "id", 1L);
        when(sessions.findById(1L)).thenReturn(Optional.of(session));
        when(telemetry.getSignalReception(1L)).thenReturn(SignalReceptionResponse.unknown(15));
        when(telemetry.getAnalysis(1L)).thenReturn(AnalysisStatusResponse.unknown());
        return session;
    }

    @Test
    void returnsObservingSessionWithoutChangingIt() throws Exception {
        ObservationSession session = session();
        mvc.perform(get("/sessions/1"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"sessionId":1,"childId":2,"status":"OBSERVING","endedAt":null}
                        """))
                .andExpect(jsonPath("$.startedAt").isNotEmpty());
        assertEquals(SessionStatus.OBSERVING, session.getStatus());
        assertNull(session.getEndedAt());
        verify(sessions).findById(1L);
        verifyNoMoreInteractions(sessions);
        verifyNoInteractions(children);
    }

    @Test
    void returnsCompletedSessionWithEndTime() throws Exception {
        ObservationSession session = session();
        session.end();
        var endedAt = session.getEndedAt();
        mvc.perform(get("/sessions/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.endedAt").isNotEmpty());
        assertEquals(endedAt, session.getEndedAt());
    }

    @Test
    void returns404ForMissingSession() throws Exception {
        when(sessions.findById(99L)).thenReturn(Optional.empty());
        mvc.perform(get("/sessions/99"))
                .andExpect(status().isNotFound());
        verify(sessions).findById(99L);
        verifyNoMoreInteractions(sessions);
    }

    @Test
    void usesReadOnlyTransaction() throws Exception {
        Transactional transaction = ObservationSessionService.class
                .getMethod("getSession", Long.class).getAnnotation(Transactional.class);
        assertNotNull(transaction);
        assertTrue(transaction.readOnly());
    }
}
