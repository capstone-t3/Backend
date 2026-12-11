package com.example.capstone.child.dto.response;

import com.example.capstone.child.entity.AvoidMethod;
import com.example.capstone.child.entity.Child;
import com.example.capstone.child.entity.BehaviorType;
import com.example.capstone.child.entity.SupportMethod;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
public class ChildProfileResponse {

    private final Long id;
    private final String nickname;
    private final List<String> communicationMethods;
    private final String speechLevel;
    private final List<String> activities;
    private final List<String> stimuli;
    private final List<SupportMethodResponse> supportMethods;
    private final List<AvoidMethodResponse> avoidMethods;
    private final Integer age;
    private final List<String> discomfortSignals;
    private final List<BehaviorType> behaviorTypes;

    public static ChildProfileResponse from(Child child) {
        return new ChildProfileResponse(
                child.getId(),
                child.getNickname(),
                List.copyOf(child.getCommunicationMethods()),
                child.getSpeechLevel(),
                List.copyOf(child.getActivities()),
                List.copyOf(child.getStimuli()),
                child.getSupportMethods().stream()
                        .map(SupportMethodResponse::from)
                        .toList(),
                child.getAvoidMethods().stream()
                        .map(AvoidMethodResponse::from)
                        .toList(),
                child.getAge(),
                List.copyOf(child.getDiscomfortSignals()),
                child.getBehaviorTypes().stream().sorted().toList()
        );
    }

    @Getter
    @AllArgsConstructor
    public static class SupportMethodResponse {

        private final String method;
        private final String applicableSituation;
        private final Boolean expertRecommended;

        public static SupportMethodResponse from(SupportMethod value) {
            return new SupportMethodResponse(
                    value.getMethod(),
                    value.getApplicableSituation(),
                    value.getExpertRecommended()
            );
        }
    }

    @Getter
    @AllArgsConstructor
    public static class AvoidMethodResponse {

        private final String method;
        private final String reason;

        public static AvoidMethodResponse from(AvoidMethod value) {
            return new AvoidMethodResponse(
                    value.getMethod(),
                    value.getReason()
            );
        }
    }
}
