package com.example.capstone.event.feedback.service;

import com.example.capstone.event.feedback.dto.FeedbackResponse;
import com.example.capstone.event.feedback.entity.FeedbackInputType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class EventFeedbackService {

    private final FeedbackStore feedbackStore;
    private final FeedbackExtractor feedbackExtractor;
    private final FeedbackAudioFiles audioFiles;

    // 외부 STT/AI 호출 중에는 DB 트랜잭션을 유지하지 않는다.
    public FeedbackResponse submitText(Long eventId, String text) {
        feedbackStore.checkEvent(eventId);
        FeedbackExtractor.Result result = feedbackExtractor.extractText(eventId, text);
        if (result.inputType() != FeedbackInputType.TEXT || !text.equals(result.transcript())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 원문과 추출 결과가 일치하지 않습니다.");
        }
        return feedbackStore.save(eventId, result);
    }

    public FeedbackResponse submitAudio(Long eventId, MultipartFile file) {
        feedbackStore.checkEvent(eventId);
        try (FeedbackAudioFiles.StoredAudio audio = audioFiles.store(file)) {
            FeedbackExtractor.Result result = feedbackExtractor.extractAudio(eventId, audio.path());
            if (result.inputType() != FeedbackInputType.AUDIO) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "피드백 입력 형식과 추출 결과가 일치하지 않습니다.");
            }
            return feedbackStore.save(eventId, result);
        }
    }
}
