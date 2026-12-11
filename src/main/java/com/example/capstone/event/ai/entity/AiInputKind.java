package com.example.capstone.event.ai.entity;

public enum AiInputKind {
    INCIDENT_AUDIO, GUARDIAN_TEXT, GUARDIAN_AUDIO, FEEDBACK_TEXT, FEEDBACK_AUDIO;

    public boolean isFeedback() { return this == FEEDBACK_TEXT || this == FEEDBACK_AUDIO; }
}
