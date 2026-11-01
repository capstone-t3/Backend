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
public class AvoidMethod {

    @Column(name = "method", nullable = false)
    private String method;

    @Column(name = "reason", length = 1000)
    private String reason;

    @Builder
    public AvoidMethod(String method, String reason) {
        this.method = method;
        this.reason = reason;
    }
}