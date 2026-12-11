package com.example.capstone.event.guidance.service;

import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
import com.example.capstone.event.guidance.repository.EventGuidanceRepository;
import com.example.capstone.event.repository.ObservationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class EventGuidanceService {

    private final ObservationEventRepository observationEventRepository;
    private final EventGuidanceRepository eventGuidanceRepository;

    @Transactional(readOnly = true)
    public GuidanceResponse getGuidance(Long eventId) {
        ObservationEvent event = observationEventRepository.findById(eventId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 사건이 존재하지 않습니다."
                ));

        // TODO: 인증 및 아동-보호자 관계 도입 후 안내 조회 권한을 검증한다.
        if (event.getInitialConfirmation() == com.example.capstone.event.entity.InitialConfirmation.FALSE_ALARM) {
            return new GuidanceResponse(eventId, com.example.capstone.event.guidance.entity.GuidanceStatus.WITHHELD,
                    java.util.List.of(), "보호자가 오알림으로 확인하여 대응 안내를 생성하지 않습니다.", null, java.util.List.of(), null, null, null);
        }
        if (event.getInitialConfirmation() != com.example.capstone.event.entity.InitialConfirmation.DISTRESS_CONFIRMED) {
            return GuidanceResponse.pending(eventId);
        }
        if (event.getStatus() == com.example.capstone.event.entity.EventStatus.GENERATING_GUIDANCE) {
            return GuidanceResponse.pending(eventId).withBasicSupport();
        }
        var situation = event.getCurrentSituation();
        if (event.contextVersion() > 0 && (situation == null || situation.getContextVersion() != event.contextVersion()
                || (situation.getConfirmation() != com.example.capstone.event.ai.entity.EventAiRecord.Match.MATCHED
                    && !(Boolean.TRUE.equals(situation.getInsufficientInformation())
                        && situation.getConfirmation() == com.example.capstone.event.ai.entity.EventAiRecord.Match.PENDING)))) {
            return GuidanceResponse.pending(eventId).withBasicSupport();
        }
        return eventGuidanceRepository.findByEvent_Id(eventId)
                .filter(guidance -> guidance.matchesContext(event))
                .filter(guidance -> guidance.getProfileSnapshot() == null
                        || guidance.getProfileSnapshot().equals(GuidanceGenerationStore.profileSnapshot(event)))
                .map(GuidanceResponse::from)
                .orElseGet(() -> situation != null && situation.getContextVersion() == event.contextVersion()
                        && Boolean.TRUE.equals(situation.getInsufficientInformation())
                        ? GuidanceResponse.pendingObservation(eventId, situation, event.contextVersion())
                        : GuidanceResponse.pending(eventId).withBasicSupport());
    }
}
