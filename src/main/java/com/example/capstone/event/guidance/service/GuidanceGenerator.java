package com.example.capstone.event.guidance.service;

import tools.jackson.databind.JsonNode;

public interface GuidanceGenerator {
    JsonNode generate(Long eventId, JsonNode input);
}
