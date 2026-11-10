package com.example.capstone.event.guidance.service;

import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.guidance.entity.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import java.util.*;

// Validate citations independently of the model. Source metadata comes from retrieval/profile, never generated prose.
final class GuidanceResultParser {
    private GuidanceResultParser() { }

    static EventGuidance parse(ObservationEvent event, JsonNode input, JsonNode result) {
        text(result, "summary", 5000);
        JsonNode questions = array(result, "questions", 3);
        for (JsonNode question : questions) require(question.isString() && !question.asString().isBlank() && question.asString().length() <= 1000);
        JsonNode candidates = array(result, "candidates", 3);
        Map<String, JsonNode> evidence = new HashMap<>();
        for (JsonNode reference : array(result, "evidence", 100)) {
            String id = text(reference, "referenceId", 255);
            require(evidence.put(id, reference) == null);
            text(reference, "text", 50000);
            text(reference, "title", 500);
            text(reference, "url", 2048);
            require("translation_draft".equals(reference.path("translationStatus").asString()));
            JsonNode pages = array(reference, "pdfPages", 100);
            require(!pages.isEmpty());
            for (JsonNode page : pages) require(page.isIntegralNumber() && page.asInt() > 0);
            array(reference, "requiredIds", 100);
        }
        for (JsonNode reference : evidence.values()) {
            for (JsonNode required : reference.path("requiredIds")) require(required.isString() && evidence.containsKey(required.asString()));
        }
        Map<String, JsonNode> experts = new HashMap<>();
        for (JsonNode expert : input.path("expertInstructions")) experts.put(expert.path("referenceId").asString(), expert);
        if ("WITHHELD".equals(result.path("status").asString())) {
            require(candidates.isEmpty());
            return EventGuidance.withheld(event, text(result, "withheldReason", 5000));
        }
        require("READY".equals(result.path("status").asString()) && !candidates.isEmpty()
                && result.path("withheldReason").isNull() && questions.isEmpty()
                && result.path("review").path("approved").isBoolean() && result.path("review").path("approved").asBoolean());
        List<GuidanceCandidate> values = new ArrayList<>();
        for (JsonNode candidate : candidates) {
            List<GuidanceSource> sources = new ArrayList<>();
            for (JsonNode source : array(candidate, "sources", 10)) {
                String id = text(source, "referenceId", 255);
                String quote = text(source, "quote", 5000);
                if ("WHO_CST".equals(source.path("sourceType").asString())) {
                    JsonNode metadata = evidence.get(id);
                    require(metadata != null && metadata.path("text").asString().contains(quote));
                    sources.add(GuidanceSource.retrieved(metadata.path("title").asString(), metadata.path("url").asString(),
                            id, metadata.path("pdfPages").toString(), quote, metadata.path("translationStatus").asString()));
                } else {
                    require("EXPERT".equals(source.path("sourceType").asString()));
                    JsonNode expert = experts.get(id);
                    require(expert != null && expert.path("method").asString().contains(quote));
                    String condition = text(expert, "applicableSituation", 1000);
                    sources.add(GuidanceSource.expert(id, text(expert, "method", 500), condition, quote));
                }
            }
            require(!sources.isEmpty());
            values.add(new GuidanceCandidate(text(candidate, "title", 500), text(candidate, "description", 5000),
                    text(candidate, "applicableWhen", 2000), sources));
        }
        return EventGuidance.ready(event, values);
    }

    static String text(JsonNode node, String key, int limit) {
        JsonNode value = node.path(key);
        require(value.isString() && !value.asString().isBlank() && value.asString().length() <= limit);
        return value.asString();
    }
    private static JsonNode array(JsonNode node, String key, int limit) {
        JsonNode value = node.path(key);
        require(value.isArray() && value.size() <= limit);
        return value;
    }
    private static void require(boolean condition) {
        if (!condition) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "대응 후보 또는 근거 검증에 실패했습니다.");
    }
}
