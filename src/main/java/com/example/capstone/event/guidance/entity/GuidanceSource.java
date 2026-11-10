package com.example.capstone.event.guidance.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.net.URI;

@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidanceSource {

    @Column(nullable = false, length = 500)
    private String title;

    @Column(length = 2048)
    private String url;

    @Column(name = "reference_section", columnDefinition = "TEXT")
    private String section;

    private String sourceType;
    private String referenceId;
    @Column(columnDefinition = "TEXT") private String quote;
    @Column(columnDefinition = "TEXT") private String pdfPagesJson;
    private String translationStatus;

    public static GuidanceSource retrieved(String title, String url, String referenceId, String pages, String quote, String translationStatus) {
        GuidanceSource source = new GuidanceSource(title, url, "PDF " + pages);
        source.sourceType = "WHO_CST";
        source.referenceId = referenceId;
        source.pdfPagesJson = pages;
        source.quote = quote;
        source.translationStatus = translationStatus;
        return source;
    }

    public static GuidanceSource expert(String referenceId, String method, String condition, String quote) {
        GuidanceSource source = new GuidanceSource();
        source.title = method;
        source.section = condition;
        source.sourceType = "EXPERT";
        source.referenceId = referenceId;
        source.quote = quote;
        return source;
    }

    public GuidanceSource(String title, String url, String section) {
        if (title == null || title.isBlank() || title.length() > 500
                || url == null || url.isBlank() || url.length() > 2048) {
            throw new IllegalArgumentException("근거 자료 제목과 URL을 입력해야 합니다.");
        }
        URI uri = URI.create(url);
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalArgumentException("근거 자료 URL은 HTTP 또는 HTTPS 주소여야 합니다.");
        }
        this.title = title;
        this.url = url;
        this.section = section;
    }
}
