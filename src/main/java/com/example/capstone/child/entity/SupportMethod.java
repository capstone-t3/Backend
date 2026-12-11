package com.example.capstone.child.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SupportMethod {

    @Column(name = "method", nullable = false)
    private String method;

    @Column(name = "applicable_situation", length = 1000)
    private String applicableSituation;

    @Column(name = "expert_recommended")
    private Boolean expertRecommended;

    @Builder
    public SupportMethod(
            String method,
            String applicableSituation,
            Boolean expertRecommended
    ) {
        this.method = method;
        this.applicableSituation = applicableSituation;
        this.expertRecommended = expertRecommended;
    }
}