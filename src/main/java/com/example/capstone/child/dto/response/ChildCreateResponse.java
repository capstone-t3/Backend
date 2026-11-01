package com.example.capstone.child.dto.response;

import com.example.capstone.child.entity.Child;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class ChildCreateResponse{

    private final Long id;
    private final String nickname;

    public static ChildCreateResponse from(Child child) {
        return new ChildCreateResponse(
                child.getId(),
                child.getNickname()
        );
    }
}