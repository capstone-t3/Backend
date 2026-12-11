package com.example.capstone.child.service;

import com.example.capstone.child.dto.request.ChildCreateRequest;
import com.example.capstone.child.dto.request.ChildUpdateRequest;
import com.example.capstone.child.dto.response.ChildCreateResponse;
import com.example.capstone.child.dto.response.ChildProfileResponse;
import com.example.capstone.child.entity.AvoidMethod;
import com.example.capstone.child.entity.Child;
import com.example.capstone.child.entity.SupportMethod;
import com.example.capstone.child.repository.ChildRepository;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ChildService {

    private final ChildRepository childRepository;

    @Transactional
    public ChildCreateResponse createChild(ChildCreateRequest request){

        List<SupportMethod> supportMethods =
                emptyIfNull(request.getSupportMethods()).stream().map(item->SupportMethod.builder().method(item.getMethod()).applicableSituation(item.getApplicableSituation()).expertRecommended(item.getExpertRecommended()).build()).toList();

        List<AvoidMethod> avoidMethods =
                emptyIfNull(request.getAvoidMethods()).stream()
                        .map(item -> AvoidMethod.builder()
                                .method(item.getMethod())
                                .reason(item.getReason())
                                .build())
                        .toList();

        Child child = Child.builder()
                .nickname(request.getNickname())
                .age(request.getAge())
                .discomfortSignals(request.getDiscomfortSignals())
                .communicationMethods(request.getCommunicationMethods())
                .speechLevel(request.getSpeechLevel())
                .activities(request.getActivities())
                .stimuli(request.getStimuli())
                .supportMethods(supportMethods)
                .avoidMethods(avoidMethods)
                .build();

        child.updateBehaviorTypes(request.getBehaviorTypes());
        Child savedChild = childRepository.save(child);

        return ChildCreateResponse.from(savedChild);
    }
    @Transactional(readOnly = true)
    public ChildProfileResponse getChildProfile(Long childId) {
        Child child = childRepository.findById(childId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 아동이 존재하지 않습니다."
                ));

        return ChildProfileResponse.from(child);
    }

    private static <T> List<T> emptyIfNull(List<T>values){
        return values ==null?Collections.emptyList():values;
    }

    @Transactional
    public ChildProfileResponse updateChildProfile(
            Long childId,
            ChildUpdateRequest request
    ) {
        Child child = childRepository.findById(childId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 아동이 존재하지 않습니다."
                ));

        List<SupportMethod> supportMethods = null;

        if (request.getSupportMethods() != null) {
            supportMethods = request.getSupportMethods().stream()
                    .map(item -> SupportMethod.builder()
                            .method(item.getMethod())
                            .applicableSituation(item.getApplicableSituation())
                            .expertRecommended(item.getExpertRecommended())
                            .build())
                    .toList();
        }

        List<AvoidMethod> avoidMethods = null;

        if (request.getAvoidMethods() != null) {
            avoidMethods = request.getAvoidMethods().stream()
                    .map(item -> AvoidMethod.builder()
                            .method(item.getMethod())
                            .reason(item.getReason())
                            .build())
                    .toList();
        }

        child.updateProfile(
                request.getNickname(),
                request.getCommunicationMethods(),
                request.getSpeechLevel(),
                request.getActivities(),
                request.getStimuli(),
                supportMethods,
                avoidMethods,
                request.getAge(),
                request.getDiscomfortSignals()
        );

        child.updateBehaviorTypes(request.getBehaviorTypes());
        return ChildProfileResponse.from(child);
    }
}
