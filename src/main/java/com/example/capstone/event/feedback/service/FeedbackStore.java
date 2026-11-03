package com.example.capstone.event.feedback.service;

import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.feedback.dto.FeedbackResponse;
import com.example.capstone.event.feedback.entity.EventFeedback;
import com.example.capstone.event.feedback.repository.EventFeedbackRepository;
import com.example.capstone.event.repository.ObservationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class FeedbackStore {

    private final ObservationEventRepository events;
    private final EventFeedbackRepository feedbacks;

    @Transactional(readOnly = true)
    public void checkEvent(Long eventId) {
        if (!events.existsById(eventId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건이 존재하지 않습니다.");
        }
        // TODO: 인증/아동-보호자 관계 도입 후 외부 AI 호출 전에 기록 권한을 검증한다.
    }

    @Transactional
    public FeedbackResponse save(Long eventId, FeedbackExtractor.Result result) {
        ObservationEvent event = events.findByIdForUpdate(eventId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건이 존재하지 않습니다."));
        EventFeedback feedback = feedbacks.save(EventFeedback.from(event, result));
        event.recordFeedback(result.actualResponse(), result.outcome());
        return FeedbackResponse.from(feedback);
    }

    @Transactional(readOnly = true)
    public FeedbackResponse getLatest(Long eventId) {
        checkEvent(eventId);
        return feedbacks.findFirstByEvent_IdOrderByIdDesc(eventId).map(FeedbackResponse::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건의 피드백이 존재하지 않습니다."));
    }
}
