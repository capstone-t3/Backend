package com.example.capstone.session.telemetry.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;

@Configuration
public class TelemetryClockConfiguration {
    @Bean
    public Clock telemetryClock() {
        return Clock.systemUTC();
    }
}
