package com.example.capstone.event.ai.dto;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter @NoArgsConstructor
public class SituationConfirmationRequest {
    @NotNull @Positive
    private Long situationId;
    @NotNull
    private Boolean matches;
}
