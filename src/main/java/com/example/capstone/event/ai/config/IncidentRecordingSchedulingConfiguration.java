package com.example.capstone.event.ai.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.incident-processing.enabled", havingValue = "true", matchIfMissing = true)
public class IncidentRecordingSchedulingConfiguration { }
