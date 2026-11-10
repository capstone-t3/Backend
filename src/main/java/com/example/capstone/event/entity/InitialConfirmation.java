package com.example.capstone.event.entity;

// 최초 보호자 확인이며 처리 단계(EventStatus)나 대응 효과(EventOutcome)와 구분한다.
public enum InitialConfirmation {
    DISTRESS_CONFIRMED,
    FALSE_ALARM,
    UNCERTAIN
}
