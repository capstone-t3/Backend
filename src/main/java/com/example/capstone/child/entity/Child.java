package com.example.capstone.child.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;


import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "children")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Child{

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String nickname;

    private Integer age;

    @ElementCollection
    @CollectionTable(name = "child_discomfort_signals", joinColumns = @JoinColumn(name = "child_id"))
    @Column(name = "discomfort_signal", nullable = false)
    private List<String> discomfortSignals = new ArrayList<>();

    @ElementCollection
    @CollectionTable(
            name = "child_communication_methods",
            joinColumns = @JoinColumn(name = "child_id")
    )
    @Column(name = "communication_method", nullable = false)
    private List<String> communicationMethods = new ArrayList<>();

    private String speechLevel;

    @ElementCollection
    @CollectionTable(name = "child_behavior_types", joinColumns = @JoinColumn(name = "child_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "behavior_type", nullable = false)
    private List<BehaviorType> behaviorTypes = new ArrayList<>();

    public void updateBehaviorTypes(List<BehaviorType> values) {
        if (values != null) {
            var distinct = values.stream().distinct().sorted().toList();
            behaviorTypes.clear();
            behaviorTypes.addAll(distinct);
        }
    }

    @ElementCollection
    @CollectionTable(
            name = "child_activities",
            joinColumns = @JoinColumn(name = "child_id")
    )
    @Column(name = "activity")
    private List<String> activities = new ArrayList<>();

    @ElementCollection
    @CollectionTable(
            name = "child_stimuli",
            joinColumns = @JoinColumn(name = "child_id")
    )
    @Column(name = "stimulus")
    private List<String> stimuli = new ArrayList<>();

    @ElementCollection
    @CollectionTable(
            name = "child_support_methods",
            joinColumns = @JoinColumn(name = "child_id")
    )
    private List<SupportMethod> supportMethods = new ArrayList<>();

    @ElementCollection
    @CollectionTable(
            name = "child_avoid_methods",
            joinColumns = @JoinColumn(name = "child_id")
    )
    private List<AvoidMethod> avoidMethods = new ArrayList<>();

    @Builder
    public Child(
            String nickname,
            List<String> communicationMethods,
            String speechLevel,
            List<String> activities,
            List<String> stimuli,
            List<SupportMethod> supportMethods,
            List<AvoidMethod> avoidMethods,
            Integer age,
            List<String> discomfortSignals
    ) {
        this.nickname = nickname;
        this.communicationMethods = copyOf(communicationMethods);
        this.speechLevel = speechLevel;
        this.activities = copyOf(activities);
        this.stimuli = copyOf(stimuli);
        this.supportMethods = copyOf(supportMethods);
        this.avoidMethods = copyOf(avoidMethods);
        this.age = age;
        this.discomfortSignals = copyOf(discomfortSignals);
    }

    private static <T> List<T> copyOf(List<T> values) {
        return values == null
                ? new ArrayList<>()
                : new ArrayList<>(values);
    }

    public void updateProfile(
            String nickname,
            List<String> communicationMethods,
            String speechLevel,
            List<String> activities,
            List<String> stimuli,
            List<SupportMethod> supportMethods,
            List<AvoidMethod> avoidMethods,
            Integer age,
            List<String> discomfortSignals
    ) {
        if (nickname != null) {
            this.nickname = nickname;
        }

        if (communicationMethods != null) {
            this.communicationMethods.clear();
            this.communicationMethods.addAll(communicationMethods);
        }

        if (speechLevel != null) {
            this.speechLevel = speechLevel;
        }

        if (activities != null) {
            this.activities.clear();
            this.activities.addAll(activities);
        }

        if (stimuli != null) {
            this.stimuli.clear();
            this.stimuli.addAll(stimuli);
        }

        if (supportMethods != null) {
            this.supportMethods.clear();
            this.supportMethods.addAll(supportMethods);
        }

        if (avoidMethods != null) {
            this.avoidMethods.clear();
            this.avoidMethods.addAll(avoidMethods);
        }
        if (age != null) {
            this.age = age;
        }
        if (discomfortSignals != null) {
            this.discomfortSignals.clear();
            this.discomfortSignals.addAll(discomfortSignals);
        }
    }
}
