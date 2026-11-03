package com.example.capstone.event.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class EventContextUpdateRequest {

    @NotBlank(message = "보완할 상황 설명을 입력해주세요.")
    @Size(max = 5000, message = "상황 설명은 5000자 이하여야 합니다.")
    private String guardianContext;
}
