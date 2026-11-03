package com.example.capstone.event.feedback.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class FeedbackTextRequest {

    @NotBlank(message = "보호자의 관찰 내용을 입력해주세요.")
    @Size(max = 5000, message = "관찰 내용은 5000자 이하여야 합니다.")
    private String text;
}
