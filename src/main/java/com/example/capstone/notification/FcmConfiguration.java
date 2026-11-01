package com.example.capstone.notification;

import java.io.IOException;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Configuration
@ConditionalOnProperty(name = "app.fcm.enabled", havingValue = "true")
public class FcmConfiguration {

    @Bean(destroyMethod = "delete")
    public FirebaseApp firebaseApp(
            @Value("${app.fcm.project-id:}") String projectId,
            @Value("${app.fcm.test-token:}") String testToken
    ) throws IOException {
        if (!StringUtils.hasText(projectId) || !StringUtils.hasText(testToken)) {
            throw new IllegalStateException("FCM_PROJECT_ID and FCM_TEST_TOKEN are required when FCM is enabled");
        }
        FirebaseOptions options = FirebaseOptions.builder()
                .setCredentials(GoogleCredentials.getApplicationDefault())
                .setProjectId(projectId)
                .setConnectTimeout(3000)
                .setReadTimeout(3000)
                .build();
        return FirebaseApp.initializeApp(options, "capstone-fcm");
    }

    @Bean
    public FirebaseMessaging firebaseMessaging(FirebaseApp firebaseApp) {
        return FirebaseMessaging.getInstance(firebaseApp);
    }
}
