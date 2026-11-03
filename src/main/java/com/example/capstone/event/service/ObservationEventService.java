package com.example.capstone.event.service;

import com.example.capstone.event.dto.response.EventDetailResponse;
import com.example.capstone.event.dto.request.EventCreateRequest;
import com.example.capstone.event.dto.request.EventContextUpdateRequest;
import com.example.capstone.event.dto.response.EventListResponse;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.repository.ObservationEventRepository;
import com.example.capstone.session.repository.ObservationSessionRepository;
import com.example.capstone.session.entity.ObservationSession;
import com.example.capstone.session.entity.SessionStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ObservationEventService {

    private final ObservationSessionRepository observationSessionRepository;
    private final ObservationEventRepository observationEventRepository;

    @Transactional
    public EventDetailResponse updateContext(Long eventId, EventContextUpdateRequest request) {
        ObservationEvent event = observationEventRepository.findById(eventId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 사건이 존재하지 않습니다."
                ));

        // TODO: 인증 및 아동-보호자 관계 도입 후 수정 권한을 검증한다.
        // 맥락 분석 연결 시 guardianContext를 우선 반영한다. 현재 재분석 작업은 등록하지 않는다.
        event.updateContext(request.getGuardianContext());
        return EventDetailResponse.from(event);
    }

    @Transactional
    public EventDetailResponse createEvent(Long sessionId, EventCreateRequest request) {
        ObservationSession session = observationSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 관찰 세션이 존재하지 않습니다."
                ));

        // TODO: 인증 및 아동-보호자 관계 도입 후 사건 생성 권한을 검증한다.
        if (session.getStatus() != SessionStatus.OBSERVING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "관찰 중인 세션에만 사건을 생성할 수 있습니다."
            );
        }

        ObservationEvent event = ObservationEvent.detect(session, request.getDetectedAt());
        return EventDetailResponse.from(observationEventRepository.save(event));
    }

    @Transactional(readOnly = true)
    public List<EventListResponse> getEvents(Long sessionId) {
        observationSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 관찰 세션이 존재하지 않습니다."
                ));

        // TODO: 인증 및 아동-보호자 관계 도입 후 세션의 조회 권한을 검증한다.
        return observationEventRepository.findBySession_IdOrderByDetectedAtDescIdDesc(sessionId)
                .stream().map(EventListResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public EventDetailResponse getEvent(Long eventId) {
        ObservationEvent event = observationEventRepository.findById(eventId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "해당 사건이 존재하지 않습니다."
                ));

        // TODO: 인증 및 아동-보호자 관계 도입 후 사건의 아동에 대한 조회 권한을 검증한다.
        return EventDetailResponse.from(event);
    }
}
