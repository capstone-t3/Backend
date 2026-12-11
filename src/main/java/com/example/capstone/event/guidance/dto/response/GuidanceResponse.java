package com.example.capstone.event.guidance.dto.response;

import com.example.capstone.event.ai.dto.AiRecordResponse;
import com.example.capstone.event.ai.entity.EventAiRecord;
import com.example.capstone.event.guidance.entity.EventGuidance;
import com.example.capstone.event.guidance.entity.GuidanceCandidate;
import com.example.capstone.event.guidance.entity.GuidanceSource;
import com.example.capstone.event.guidance.entity.GuidanceStatus;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Getter
@AllArgsConstructor
public class GuidanceResponse {
    private static final Pattern ACTION_MARKER = Pattern.compile("\\b(?:(?i:ACTION[_ ]?[123])|PREPARE|SAY|CONDITION)\\b");

    private static boolean hasActionMarker(String text) {
        return text != null && ACTION_MARKER.matcher(text).find();
    }

    private final Long eventId;
    private final GuidanceStatus status;
    private final List<CandidateResponse> candidates;
    private final String withheldReason;

    @JsonIgnore
    private String summary;
    private List<String> questions = List.of();
    private java.time.Instant generatedAt;
    private BasicSupport basicSupport;
    private ActionPlan actionPlan;

    public static GuidanceResponse pending(Long eventId) {
        return new GuidanceResponse(eventId, GuidanceStatus.PENDING, List.of(), null, null, List.of(), null, null, null);
    }

    public static GuidanceResponse from(EventGuidance guidance) {
        ActionPlan plan = guidance.getActionPlanJson() == null ? null
                : JsonMapper.builder().build().readValue(guidance.getActionPlanJson(), ActionPlan.class);
        return new GuidanceResponse(
                guidance.getEvent().getId(),
                guidance.getStatus(),
                guidance.getCandidates().stream().map(CandidateResponse::from).toList(),
                guidance.getWithheldReason(), guidance.getSituationSummary(),
                guidance.getQuestionsJson() == null ? List.of() : JsonMapper.builder().build().readTree(guidance.getQuestionsJson())
                        .valueStream().map(JsonNode::asString).toList(), guidance.getGeneratedAt(),
                guidance.getStatus() == GuidanceStatus.WITHHELD && plan == null ? BasicSupport.general() : null, plan
        );
    }

    public GuidanceResponse withBasicSupport() {
        basicSupport = BasicSupport.general();
        return this;
    }

    public static GuidanceResponse pendingObservation(Long eventId, EventAiRecord situation, long contextVersion) {
        var response = pending(eventId).withBasicSupport();
        var summary = AiRecordResponse.from(situation, contextVersion).getGuardianSummary();
        String question = summary == null ? null : summary.confirmationQuestion();
        if (question == null || question.isBlank()) question = response.basicSupport.confirmationQuestion();
        response.summary = summary == null || summary.observed() == null
                ? "아이의 반응과 직전 상황을 더 확인해야 합니다." : summary.observed();
        response.questions = List.of(question);
        response.actionPlan = new ActionPlan(response.summary, null, List.of(), null, question);
        return response;
    }

    public record BasicSupport(String title, List<String> actions, String confirmationQuestion) {
        private static BasicSupport general() {
            return new BasicSupport("상황을 확인하는 동안 할 수 있는 기본 대응", List.of(
                    "지금 하던 요구나 질문을 잠시 멈추고 아이가 반응할 시간을 주세요.",
                    "말을 줄이고 차분히 곁에 있어 주세요. 줄일 수 있는 주변 자극이 있다면 잠시 줄여 보세요."),
                    "아이가 불편해하기 직전에 무엇이 있었고, 그때 아이가 어떻게 반응했나요?");
        }
    }

    public record ActionPlan(@JsonIgnore String situationSummary, String possibleCause, List<String> actions,
                             String say, String confirmationQuestion) {
        public ActionPlan {
            actions = actions.stream().filter(step -> !hasActionMarker(step)).toList();
            if (hasActionMarker(say)) say = null;
        }

        public String getPrimaryInstruction() {
            if (confirmationQuestion != null) return confirmationQuestion;
            return actions.isEmpty() ? null : actions.get(0);
        }
    }

    @Getter
    @AllArgsConstructor
    public static class CandidateResponse {

        private final Long id;
        private final String title;
        private final String description;
        private final List<SourceResponse> sources;
        private final String applicableWhen;
        private final VideoLink videoLink;

        public static CandidateResponse from(GuidanceCandidate candidate) {
            String description = candidate.getDescription().lines().filter(line -> !hasActionMarker(line))
                    .collect(java.util.stream.Collectors.joining("\n"));
            return new CandidateResponse(candidate.getId(), candidate.getTitle(), description,
                    candidate.getSources().stream().map(SourceResponse::from).toList(), candidate.getApplicableWhen(),
                    candidate.getYoutubeVideoId() == null ? null
                            : new VideoLink("유튜브 영상 열기", "https://www.youtube.com/watch?v=" + candidate.getYoutubeVideoId()));
        }
    }

    public record VideoLink(String label, String url) {}

    @Getter
    @AllArgsConstructor
    public static class SourceResponse {

        private final String title;
        private final String url;
        private final String section;
        private final String sourceType;
        private final String referenceId;
        private final String quote;
        private final JsonNode pdfPages;
        private final String translationStatus;

        public static SourceResponse from(GuidanceSource source) {
            return new SourceResponse(source.getTitle(), source.getUrl(), source.getSection(), source.getSourceType(),
                    source.getReferenceId(), source.getQuote(), source.getPdfPagesJson() == null ? null :
                    JsonMapper.builder().build().readTree(source.getPdfPagesJson()), source.getTranslationStatus());
        }
    }
}
