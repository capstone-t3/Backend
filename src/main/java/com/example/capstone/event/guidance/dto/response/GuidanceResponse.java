package com.example.capstone.event.guidance.dto.response;

import com.example.capstone.event.guidance.entity.EventGuidance;
import com.example.capstone.event.guidance.entity.GuidanceCandidate;
import com.example.capstone.event.guidance.entity.GuidanceSource;
import com.example.capstone.event.guidance.entity.GuidanceStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Getter
@AllArgsConstructor
public class GuidanceResponse {

    private final Long eventId;
    private final GuidanceStatus status;
    private final List<CandidateResponse> candidates;
    private final String withheldReason;

    private String summary;
    private List<String> questions = List.of();
    private java.time.Instant generatedAt;

    public static GuidanceResponse pending(Long eventId) {
        return new GuidanceResponse(eventId, GuidanceStatus.PENDING, List.of(), null, null, List.of(), null);
    }

    public static GuidanceResponse from(EventGuidance guidance) {
        return new GuidanceResponse(
                guidance.getEvent().getId(),
                guidance.getStatus(),
                guidance.getCandidates().stream().map(CandidateResponse::from).toList(),
                guidance.getWithheldReason(), guidance.getSituationSummary(),
                guidance.getQuestionsJson() == null ? List.of() : JsonMapper.builder().build().readTree(guidance.getQuestionsJson())
                        .valueStream().map(JsonNode::asString).toList(), guidance.getGeneratedAt()
        );
    }

    @Getter
    @AllArgsConstructor
    public static class CandidateResponse {

        private final Long id;
        private final String title;
        private final String description;
        private final List<SourceResponse> sources;
        private final String applicableWhen;

        public static CandidateResponse from(GuidanceCandidate candidate) {
            return new CandidateResponse(candidate.getId(), candidate.getTitle(), candidate.getDescription(),
                    candidate.getSources().stream().map(SourceResponse::from).toList(), candidate.getApplicableWhen());
        }
    }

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
