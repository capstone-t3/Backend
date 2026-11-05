package com.example.capstone.analysis;

import com.example.capstone.analysis.controller.AnalysisController;
import com.example.capstone.notification.FcmNotificationService;
import com.example.capstone.session.telemetry.service.TelemetryRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.*;

class AnalysisControllerTests {
    private final FcmNotificationService notificationService = mock(FcmNotificationService.class);
    private final TelemetryRecorder telemetry = mock(TelemetryRecorder.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AnalysisController(notificationService, telemetry)).build();
    private static final String VALID = """
            {"resultId":"test-result", "sessionId":"test-session", "subjectId":"S2",
             "startOffsetMs":0, "endOffsetMs":10000, "state":"DUMMY_TEST", "isDummy":true}
            """;

    @Test
    void acceptsDummyJson() throws Exception {
        mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON)
                .content(VALID)).andExpect(status().isAccepted());
        verify(notificationService).sendDummyResult(any());
    }

    @Test
    void rejectsInvalidResults() throws Exception {
        for (String body : new String[] {
                VALID.replace("10000", "9000"),
                VALID.replace("10000", "0"),
                VALID.replace("true", "false"),
                VALID.replace("true", "null"),
                VALID.replace("DUMMY_TEST", "STRESS"),
                VALID.replace("test-session", ""),
                VALID.replace("\"startOffsetMs\":0", "\"startOffsetMs\":-1")
        }) {
            mvc.perform(post("/api/v1/analysis-results").contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(notificationService);
    }
}
