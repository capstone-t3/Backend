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

    @Column(nullable = false, length = 2048)
    private String url;

    @Column(name = "reference_section", columnDefinition = "TEXT")
    private String section;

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
