package com.example.capstone.session.telemetry.dto;

import com.example.capstone.session.telemetry.entity.DummyAnalysisReceipt;
import lombok.AllArgsConstructor;
import lombok.Getter;
import java.time.Instant;

@Getter
@AllArgsConstructor
public class AnalysisStatusResponse {
    public enum Status { UNKNOWN }

    private final Status status;
    private final Instant lastActualResultAt;
    private final DummyResult lastDummyResult;

    public static AnalysisStatusResponse unknown() {
        return new AnalysisStatusResponse(Status.UNKNOWN, null, null);
    }

    public static AnalysisStatusResponse withDummy(DummyAnalysisReceipt receipt) {
        return new AnalysisStatusResponse(Status.UNKNOWN, null,
                new DummyResult(receipt.getResultId(), receipt.getReceivedAt(), receipt.getState(), true));
    }

    @Getter
    @AllArgsConstructor
    public static class DummyResult {
        private final String resultId;
        private final Instant receivedAt;
        private final String state;
        private final Boolean isDummy;
    }
}
