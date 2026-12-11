package com.example.capstone.child.dto.response;

import com.example.capstone.child.entity.Child;
import com.example.capstone.child.entity.BehaviorType;
import lombok.AllArgsConstructor;
import lombok.Getter;
import java.util.List;

@Getter
@AllArgsConstructor
public class ChildCreateResponse{

    private final Long id;
    private final String nickname;
    private final Integer age;
    private final List<String> discomfortSignals;
    private final List<BehaviorType> behaviorTypes;

    public static ChildCreateResponse from(Child child) {
        return new ChildCreateResponse(
                child.getId(),
                child.getNickname(),
                child.getAge(),
                List.copyOf(child.getDiscomfortSignals()),
                child.getBehaviorTypes().stream().sorted().toList()
        );
    }
}
