package com.example.capstone.event.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Getter
@NoArgsConstructor
public class EventCreateRequest {

    @NotNull(message = "감지 시각을 입력해주세요.")
    private Instant detectedAt;
}
