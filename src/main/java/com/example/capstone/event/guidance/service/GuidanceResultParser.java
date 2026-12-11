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
        validateActionPlan(result, candidates, questions);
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
        JsonNode reusedRating = result.path("reusedHelpfulRatingId");
        if (!reusedRating.isMissingNode() && !reusedRating.isNull()) {
            require(reusedRating.isString() && candidates.size() == 1 && input.path("responseHistory").valueStream()
                    .anyMatch(rating -> rating.path("score").asInt() == 1
                            && reusedRating.asString().equals(rating.path("id").asString())));
        }
        List<GuidanceCandidate> values = new ArrayList<>();
        boolean profileOnly = "PROFILE".equals(result.path("guidanceBasis").asString());
        boolean directObservation = "OBSERVATION".equals(result.path("guidanceBasis").asString());
        if (directObservation) {
            JsonNode assessment = result.path("situationAssessment");
            require(!input.path("observationOnly").asBoolean() && result.hasNonNull("actionPlan")
                    && Set.of("IMMEDIATE_DISCOMFORT", "EXPRESSED_REQUEST").contains(assessment.path("priority").asString()));
            text(assessment, "evidenceQuote", 180);
        }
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
            if (profileOnly) {
                require(sources.isEmpty() && !input.path("observationOnly").asBoolean());
                JsonNode refs = array(candidate, "profileReferences", 5);
                require(!refs.isEmpty());
                for (JsonNode ref : refs) require(isProfileReference(input.path("childProfile"), ref));
            } else if (directObservation) {
                require(sources.isEmpty());
            } else {
                require(!sources.isEmpty());
            }
            JsonNode video = candidate.path("youtubeVideoId");
            String videoId = null;
            if (!video.isMissingNode() && !video.isNull()) {
                videoId = text(candidate, "youtubeVideoId", 11);
                require(videoId.matches("[A-Za-z0-9_-]{11}")
                        && result.path("review").path("videoAppropriate").asBoolean());
            }
            String title = text(candidate, "title", 500);
            String description = text(candidate, "description", 5000);
            String applicableWhen = text(candidate, "applicableWhen", 2000);
            values.add(profileOnly || directObservation ? GuidanceCandidate.fromProfile(title, description, applicableWhen, videoId)
                    : new GuidanceCandidate(title, description, applicableWhen, sources, videoId));
        }
        return EventGuidance.ready(event, values);
    }

    private static void validateActionPlan(JsonNode result, JsonNode candidates, JsonNode questions) {
        JsonNode plan = result.path("actionPlan");
        if (plan.isMissingNode() || plan.isNull()) return;
        require(text(plan, "situationSummary", 160).equals(result.path("summary").asString()));
        if (!plan.path("possibleCause").isNull()) text(plan, "possibleCause", 120);
        JsonNode steps = array(plan, "actions", 3);
        JsonNode say = plan.path("say");
        JsonNode question = plan.path("confirmationQuestion");
        if ("READY".equals(result.path("status").asString())) {
            require(candidates.size() == 1 && steps.size() >= 2 && steps.equals(candidates.get(0).path("actions"))
                    && say.equals(candidates.get(0).path("say")) && question.isNull());
            for (JsonNode step : steps) require(step.isString() && !step.asString().isBlank() && step.asString().length() <= 120);
            if (!say.isNull()) text(plan, "say", 60);
        } else {
            require(steps.isEmpty() && say.isNull());
            if (questions.isEmpty()) require(question.isNull());
            else require(text(plan, "confirmationQuestion", 1000).equals(questions.get(0).asString()));
        }
    }

    private static boolean isProfileReference(JsonNode profile, JsonNode reference) {
        if (!reference.isString() || !reference.asString().matches(
                "(behaviorTypes|activities|stimuli|supportMethods|avoidMethods|communicationMethods|discomfortSignals|speechLevel):[0-9]{1,6}"))
            return false;
        String[] parts = reference.asString().split(":");
        JsonNode field = profile.path(parts[0]);
        int index = Integer.parseInt(parts[1]);
        return field.isArray() ? index < field.size() : index == 0 && field.isString() && !field.asString().isBlank();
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
