package com.example.capstone.event.entity;

// 보호자가 기록한 대응 결과이며 사건 처리 단계와 독립적이다.
public enum EventOutcome {
    EFFECTIVE,
    INEFFECTIVE,
    UNKNOWN,
    FALSE_ALARM
}
