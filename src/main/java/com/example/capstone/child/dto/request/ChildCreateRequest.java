package com.example.capstone.child.dto.request;

import jakarta.validation.Valid;
import com.example.capstone.child.entity.BehaviorType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Getter
@NoArgsConstructor
public class ChildCreateRequest {

    @NotBlank(message = "아동 별명을 입력해주세요.")
    private String nickname;

    @PositiveOrZero(message = "만 나이는 0 이상이어야 합니다.")
    private Integer age;

    private List<@NotBlank String> discomfortSignals = new ArrayList<>();

    @NotEmpty(message = "의사소통 방식을 하나 이상 선택해주세요.")
    private List<
            @NotBlank(message = "의사소통 방식은 비어 있을 수 없습니다.")
                    String> communicationMethods = new ArrayList<>();

    private String speechLevel;

    private List<@NotNull BehaviorType> behaviorTypes = new ArrayList<>();

    private List<@NotBlank String> activities = new ArrayList<>();

    private List<@NotBlank String> stimuli = new ArrayList<>();

    @Valid
    private List<SupportMethodRequest> supportMethods = new ArrayList<>();

    @Valid
    private List<AvoidMethodRequest> avoidMethods = new ArrayList<>();

    @Getter
    @NoArgsConstructor
    public static class SupportMethodRequest {

        @NotBlank(message = "지원 방법을 입력해주세요.")
        private String method;

        private String applicableSituation;

        private Boolean expertRecommended;
    }

    @Getter
    @NoArgsConstructor
    public static class AvoidMethodRequest {

        @NotBlank(message = "피해야 할 방법을 입력해주세요.")
        private String method;

        private String reason;
    }
}
