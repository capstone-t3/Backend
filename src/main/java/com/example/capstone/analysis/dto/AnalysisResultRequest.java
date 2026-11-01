package com.example.capstone.analysis.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class AnalysisResultRequest {

    @NotBlank
    private String resultId;

    @NotBlank
    private String sessionId;

    @NotBlank
    private String subjectId;

    @NotNull
    @PositiveOrZero
    private Long startOffsetMs;

    @NotNull
    @PositiveOrZero
    private Long endOffsetMs;

    @NotBlank
    @Pattern(regexp = "DUMMY_TEST", message = "only connection-test results are supported")
    private String state;

    // Wrapper Boolean preserves the JSON property name 'isDummy'.
    @NotNull
    @AssertTrue(message = "only dummy results are supported")
    private Boolean isDummy;

    @AssertTrue(message = "analysis window must be exactly 10000ms")
    public boolean isWindowValid() {
        return startOffsetMs == null || endOffsetMs == null
                || (endOffsetMs > startOffsetMs && endOffsetMs - startOffsetMs == 10000);
    }
}
