package com.example.capstone.event.dto.request;

import com.example.capstone.event.entity.InitialConfirmation;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class EventConfirmationRequest {

    @NotNull(message = "최초 상황 확인 결과를 선택해주세요.")
    private InitialConfirmation confirmation;
}
