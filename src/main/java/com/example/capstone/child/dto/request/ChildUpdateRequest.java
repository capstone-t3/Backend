package com.example.capstone.child.dto.request;

import jakarta.validation.Valid;
import com.example.capstone.child.entity.BehaviorType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
public class ChildUpdateRequest {

    // null은 허용하지만 빈 문자열과 공백만 있는 값은 거부
    @jakarta.validation.constraints.Pattern(
            regexp = "(?s).*\\S.*",
            message = "아동 별명은 비어 있을 수 없습니다."
    )
    private String nickname;

    @PositiveOrZero(message = "만 나이는 0 이상이어야 합니다.")
    private Integer age;

    // null/생략은 유지, []는 비우기.
    private List<@NotBlank String> discomfortSignals;

    // null은 유지, 빈 목록은 거부
    @Size(min = 1, message = "의사소통 방식을 하나 이상 선택해주세요.")
    private List<@NotBlank String> communicationMethods;

    private String speechLevel;

    private List<@NotNull BehaviorType> behaviorTypes;

    private List<@NotBlank String> activities;

    private List<@NotBlank String> stimuli;

    @Valid
    private List<ChildCreateRequest.SupportMethodRequest> supportMethods;

    @Valid
    private List<ChildCreateRequest.AvoidMethodRequest> avoidMethods;
}
