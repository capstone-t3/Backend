package com.example.capstone.event.ai.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class AiProcessingException extends ResponseStatusException {
    private final String failureCode;

    public AiProcessingException(int status, String failureCode, String message) {
        super(HttpStatus.valueOf(status), message);
        this.failureCode = failureCode;
    }

    public String getFailureCode() { return failureCode; }

    public static String codeOf(RuntimeException error) {
        if (error instanceof AiProcessingException processing) return processing.getFailureCode();
        if (error instanceof ResponseStatusException status) return "HTTP_" + status.getStatusCode().value();
        return "PROCESSING_FAILED";
    }
}
