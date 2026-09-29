package com.example.capstone.notification;

import com.example.capstone.analysis.dto.AnalysisResultRequest;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.Notification;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FcmNotificationServiceTests {
    @SuppressWarnings("unchecked")
    private final ObjectProvider<FirebaseMessaging> provider = mock(ObjectProvider.class);
    private final FirebaseMessaging messaging = mock(FirebaseMessaging.class);

    private AnalysisResultRequest result() {
        AnalysisResultRequest result = new AnalysisResultRequest();
        result.setResultId("test-result");
        result.setSessionId("test-session");
        result.setSubjectId("S2");
        result.setStartOffsetMs(0L);
        result.setEndOffsetMs(10000L);
        result.setState("DUMMY_TEST");
        result.setIsDummy(true);
        return result;
    }

    @Test
    void disabledDoesNotInitializeFirebase() {
        new FcmNotificationService(provider, false, "").sendDummyResult(result());
        verifyNoInteractions(provider, messaging);
    }

    @Test
    void sendsTestNotificationAndSkipsRepeatedResult() throws Exception {
        when(provider.getObject()).thenReturn(messaging);
        when(messaging.send(any(Message.class))).thenReturn("projects/test/messages/1");
        FcmNotificationService service = new FcmNotificationService(provider, true, "test-token");
        service.sendDummyResult(result());
        service.sendDummyResult(result());
        ArgumentCaptor<Message> captured = ArgumentCaptor.forClass(Message.class);
        verify(messaging, times(1)).send(captured.capture());
        Message message = captured.getValue();
        assertEquals("test-token", ReflectionTestUtils.getField(message, "token"));
        Notification notification = (Notification) ReflectionTestUtils.getField(message, "notification");
        assertEquals("[테스트] 분석 결과 수신", ReflectionTestUtils.getField(notification, "title"));
        Map<?, ?> data = (Map<?, ?>) ReflectionTestUtils.getField(message, "data");
        assertEquals("true", data.get("isDummy"));
        assertEquals("DUMMY_TEST", data.get("state"));
        assertEquals("10000", data.get("endOffsetMs"));
        assertEquals("test-result", data.get("resultId"));
    }

    @Test
    void failedSendReturns503AndCanBeRetried() throws Exception {
        when(provider.getObject()).thenReturn(messaging);
        when(messaging.send(any(Message.class)))
                .thenThrow(mock(FirebaseMessagingException.class)).thenReturn("message-id");
        FcmNotificationService service = new FcmNotificationService(provider, true, "test-token");
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.sendDummyResult(result()));
        assertEquals(503, exception.getStatusCode().value());
        service.sendDummyResult(result());
        service.sendDummyResult(result());
        verify(messaging, times(2)).send(any(Message.class));
    }

    @Test
    void enabledConfigurationRequiresProjectAndTokenBeforeReadingCredentials() {
        FcmConfiguration configuration = new FcmConfiguration();
        assertThrows(IllegalStateException.class, () -> configuration.firebaseApp("", "token"));
        assertThrows(IllegalStateException.class, () -> configuration.firebaseApp("project", ""));
    }
}