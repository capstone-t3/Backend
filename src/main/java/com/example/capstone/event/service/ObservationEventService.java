package com.example.capstone.event.service;

import com.example.capstone.event.dto.response.EventDetailResponse;
import com.example.capstone.event.dto.request.EventCreateRequest;
import com.example.capstone.event.dto.request.EventContextUpdateRequest;
import com.example.capstone.event.dto.request.EventConfirmationRequest;
import com.example.capstone.event.ai.service.SituationService;
import com.example.capstone.event.ai.dto.SituationConfirmationRequest;
import org.springframework.web.multipart.MultipartFile;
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
    private final SituationService situationService;

    @Transactional
    public EventDetailResponse confirmInitially(Long eventId, EventConfirmationRequest request) {
        ObservationEvent event = observationEventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건이 존재하지 않습니다."));
        // TODO: 인증/아동-보호자 관계 도입 후 최초 확인 권한을 검증한다.
        if (event.getInitialConfirmation() != request.getConfirmation() && event.getLatestAiAttempt() != null
                && event.getLatestAiAttempt().getStatus() == com.example.capstone.event.ai.entity.EventAiRecord.Status.PROCESSING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "분석 처리 중에는 최초 확인 결과를 변경할 수 없습니다.");
        }
        if (event.getInitialConfirmation() != null
                && event.getInitialConfirmation() != com.example.capstone.event.entity.InitialConfirmation.UNCERTAIN
                && event.getInitialConfirmation() != request.getConfirmation()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 다른 결과로 최초 확인된 사건입니다.");
        }
        event.confirmInitially(request.getConfirmation());
        return EventDetailResponse.from(event);
    }

    public EventDetailResponse updateContext(Long eventId, EventContextUpdateRequest request) {
        situationService.supplementText(eventId, request.getGuardianContext());
        return situationService.getEvent(eventId);
    }

    public EventDetailResponse updateContextAudio(Long eventId, MultipartFile file) {
        situationService.supplementAudio(eventId, file);
        return situationService.getEvent(eventId);
    }

    public EventDetailResponse confirmSituation(Long eventId, SituationConfirmationRequest request) {
        situationService.confirm(eventId, request.getSituationId(), request.getMatches());
        return situationService.getEvent(eventId);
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
        return situationService.getEvent(eventId);
    }
}
