package com.example.capstone.event.guidance.dto.response;

import com.example.capstone.event.guidance.entity.EventGuidance;
import com.example.capstone.event.guidance.entity.GuidanceCandidate;
import com.example.capstone.event.guidance.entity.GuidanceSource;
import com.example.capstone.event.guidance.entity.GuidanceStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
public class GuidanceResponse {

    private final Long eventId;
    private final GuidanceStatus status;
    private final List<CandidateResponse> candidates;
    private final String withheldReason;

    public static GuidanceResponse pending(Long eventId) {
        return new GuidanceResponse(eventId, GuidanceStatus.PENDING, List.of(), null);
    }

    public static GuidanceResponse from(EventGuidance guidance) {
        return new GuidanceResponse(
                guidance.getEvent().getId(),
                guidance.getStatus(),
                guidance.getCandidates().stream().map(CandidateResponse::from).toList(),
                guidance.getWithheldReason()
        );
    }

    @Getter
    @AllArgsConstructor
    public static class CandidateResponse {

        private final Long id;
        private final String title;
        private final String description;
        private final List<SourceResponse> sources;

        public static CandidateResponse from(GuidanceCandidate candidate) {
            return new CandidateResponse(candidate.getId(), candidate.getTitle(), candidate.getDescription(),
                    candidate.getSources().stream().map(SourceResponse::from).toList());
        }
    }

    @Getter
    @AllArgsConstructor
    public static class SourceResponse {

        private final String title;
        private final String url;
        private final String section;

        public static SourceResponse from(GuidanceSource source) {
            return new SourceResponse(source.getTitle(), source.getUrl(), source.getSection());
        }
    }
}
