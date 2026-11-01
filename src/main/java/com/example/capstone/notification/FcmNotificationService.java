package com.example.capstone.notification;

import java.util.LinkedHashSet;
import java.util.Set;

import com.example.capstone.analysis.dto.AnalysisResultRequest;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;


@Service
public class FcmNotificationService {

    private static final Logger log = LoggerFactory.getLogger(FcmNotificationService.class);
    private final ObjectProvider<FirebaseMessaging> messagingProvider;
    private final boolean enabled;
    private final String testToken;
    // Local test only: bounded, in-memory deduplication; cleared on server restart.
    private final Set<String> sentResultIds = new LinkedHashSet<>();

    public FcmNotificationService(
            ObjectProvider<FirebaseMessaging> messagingProvider,
            @Value("${app.fcm.enabled:false}") boolean enabled,
            @Value("${app.fcm.test-token:}") String testToken
    ) {
        this.messagingProvider = messagingProvider;
        this.enabled = enabled;
        this.testToken = testToken;
    }

    public synchronized void sendDummyResult(AnalysisResultRequest result) {
        if (!enabled) {
            log.info("FCM disabled: resultId={}", result.getResultId());
            return;
        }
        if (!Boolean.TRUE.equals(result.getIsDummy()) || !"DUMMY_TEST".equals(result.getState())) {
            throw new IllegalArgumentException("Only dummy test notifications are supported");
        }
        if (sentResultIds.contains(result.getResultId())) {
            log.info("FCM duplicate skipped: resultId={}", result.getResultId());
            return;
        }
        Message message = buildMessage(result, testToken);
        try {
            String messageId = messagingProvider.getObject().send(message);
            sentResultIds.add(result.getResultId());
            if (sentResultIds.size() > 1000) {
                sentResultIds.remove(sentResultIds.iterator().next());
            }
            log.info("FCM accepted: resultId={}, messageId={}", result.getResultId(), messageId);
        } catch (FirebaseMessagingException exception) {
            MessagingErrorCode code =exception.getMessagingErrorCode();
            if (code == MessagingErrorCode.UNREGISTERED || code == MessagingErrorCode.INVALID_ARGUMENT || code == MessagingErrorCode.SENDER_ID_MISMATCH || code == MessagingErrorCode.THIRD_PARTY_AUTH_ERROR) {
                log.warn("FCM non-retryable failure: resultId={},code={}", result.getResultId(), code);
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "FCM request rejected; check FCM_TEST_TOKEN and Firebase configuration");
            }

            log.warn("FCM failed: resultId={}, code={}",
                    result.getResultId(), code);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "FCM send failed; check server error code and Firebase configuration");
        }
    }

    static Message buildMessage(AnalysisResultRequest result, String token) {
        return Message.builder()
                .setToken(token)
                .setNotification(Notification.builder()
                        .setTitle("[테스트] 분석 결과 수신")
                        .setBody("더미 분석 결과가 도착했습니다. 실제 스트레스 판정이 아닙니다.")
                        .build())
                .setAndroidConfig(AndroidConfig.builder()
                        .setPriority(AndroidConfig.Priority.HIGH)
                        .setTtl(60_000)
                        .setNotification(AndroidNotification.builder()
                                .setTag(result.getResultId())
                                .build())
                        .build())
                .putData("resultId", result.getResultId())
                .putData("sessionId", result.getSessionId())
                .putData("subjectId", result.getSubjectId())
                .putData("startOffsetMs", result.getStartOffsetMs().toString())
                .putData("endOffsetMs", result.getEndOffsetMs().toString())
                .putData("state", result.getState())
                .putData("isDummy", "true")
                .build();
    }
}
