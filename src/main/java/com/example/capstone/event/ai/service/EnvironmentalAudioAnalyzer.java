package com.example.capstone.event.ai.service;

import tools.jackson.databind.JsonNode;
import java.nio.file.Path;

public interface EnvironmentalAudioAnalyzer {
    JsonNode analyze(Long eventId, Long sessionId, Path originalAudio, long offsetMs);
}
