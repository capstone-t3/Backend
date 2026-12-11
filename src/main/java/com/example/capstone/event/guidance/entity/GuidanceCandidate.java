package com.example.capstone.event.guidance.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "guidance_candidates")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidanceCandidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "guidance_id", nullable = false)
    private EventGuidance guidance;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(columnDefinition = "TEXT") private String applicableWhen;
    @Column(length = 11) private String youtubeVideoId;

    public GuidanceCandidate(String title, String description, String applicableWhen, List<GuidanceSource> sources) {
        this(title, description, sources);
        this.applicableWhen = applicableWhen;
    }

    public GuidanceCandidate(String title, String description, String applicableWhen, List<GuidanceSource> sources,
            String youtubeVideoId) {
        this(title, description, applicableWhen, sources);
        this.youtubeVideoId = youtubeVideoId;
    }

    void attachReplacement(EventGuidance guidance) { this.guidance = guidance; }

    @ElementCollection
    @CollectionTable(name = "guidance_candidate_sources", joinColumns = @JoinColumn(name = "candidate_id"))
    @OrderColumn(name = "source_order")
    private List<GuidanceSource> sources = new ArrayList<>();

    public GuidanceCandidate(String title, String description, List<GuidanceSource> sources) {
        this(title, description, sources, false);
    }

    public static GuidanceCandidate fromProfile(String title, String description, String applicableWhen,
            String youtubeVideoId) {
        var candidate = new GuidanceCandidate(title, description, List.of(), true);
        candidate.applicableWhen = applicableWhen;
        candidate.youtubeVideoId = youtubeVideoId;
        return candidate;
    }

    private GuidanceCandidate(String title, String description, List<GuidanceSource> sources, boolean profileOnly) {
        if (title == null || title.isBlank() || title.length() > 500
                || description == null || description.isBlank()
                || sources == null || (!profileOnly && sources.isEmpty())
                || sources.stream().anyMatch(source -> source == null)) {
            throw new IllegalArgumentException("대응 후보에는 제목, 설명 및 하나 이상의 근거 출처가 필요합니다.");
        }
        this.title = title;
        this.description = description;
        this.sources = new ArrayList<>(sources);
    }

    void attachTo(EventGuidance guidance) {
        if (this.guidance != null) {
            throw new IllegalArgumentException("이미 안내에 등록된 대응 후보입니다.");
        }
        this.guidance = guidance;
    }
}
