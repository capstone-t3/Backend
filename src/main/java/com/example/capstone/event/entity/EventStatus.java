package com.example.capstone.event.entity;

// 사건의 처리 단계이며 스트레스, 회복 또는 피드백 작성 여부를 나타내지 않는다.
public enum EventStatus {
    DETECTED,
    ANALYZING,
    AWAITING_CONFIRMATION,
    CONTEXT_CONFIRMED,
    GENERATING_GUIDANCE,
    GUIDANCE_READY,
    GUIDANCE_WITHHELD,
    CLOSED
}
