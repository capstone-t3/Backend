package com.example.capstone.sensor.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class SensorBatchRequest {

    // 누구의 데이터인지
    @NotBlank
    @Size(max = 255)
    private String subjectId;

    // 어느 재생 실행에서 보낸 데이터인지
    @NotBlank
    @Size(max = 255)
    private String sessionId;

    @Positive
    private Long observationSessionId;

    // 전송 묶음 순서: 0, 1, 2, ...
    @NotNull
    @PositiveOrZero
    private Long sequence;

    // 원본 기록 기준 이 묶음의 시작 위치 (밀리초)
    @NotNull
    @PositiveOrZero
    private Long startOffsetMs;

    // 묶음에 포함된 시간 길이 (1초 = 1000밀리초)
    @NotNull
    @Positive
    private Integer durationMs;

    // 재생기가 요청을 보낸 시각
    @NotNull
    private Instant sentAt;

    // BVP 원시값 목록
    @NotEmpty
    private List<@NotNull Double> bvp;

    // X·Y·Z 가속도 값 목록
    @NotEmpty
    @Valid
    private List<@NotNull AccSample> acc;

    // EDA 원시값 목록
    @NotEmpty
    private List<@NotNull Double> eda;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class AccSample {

        @NotNull
        private Double x;

        @NotNull
        private Double y;

        @NotNull
        private Double z;
    }
}
