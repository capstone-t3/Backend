package com.example.capstone.recorder.core;

public enum UploadDecision {
    SUCCESS, RETRY, FAILED;
    public static UploadDecision forResponse(int status, int previousAttempts) {
        if (status == 202) return SUCCESS;
        boolean transientFailure = status <= 0 || status == 408 || status == 429 || status >= 500 && status <= 599;
        return transientFailure && previousAttempts < 4 ? RETRY : FAILED;
    }
}
