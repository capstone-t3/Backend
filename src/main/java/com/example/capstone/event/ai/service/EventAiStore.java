package com.example.capstone.event.ai.service;

import com.example.capstone.event.ai.entity.*;
import com.example.capstone.event.ai.repository.EventAiRecordRepository;
import com.example.capstone.event.entity.ObservationEvent;
import com.example.capstone.event.feedback.repository.EventFeedbackRepository;
import com.example.capstone.event.repository.ObservationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class EventAiStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ObservationEventRepository events;
    private final EventAiRecordRepository records;
    private final EventFeedbackRepository feedbacks;
    private final com.example.capstone.event.guidance.repository.EventGuidanceRepository guidances;
    private final com.example.capstone.event.guidance.repository.GuidanceGenerationRepository guidanceRuns;

    @Transactional(readOnly = true)
    public com.example.capstone.event.dto.response.EventDetailResponse getEvent(Long id) {
        return com.example.capstone.event.dto.response.EventDetailResponse.from(event(id, false),
                guidances.findByEvent_Id(id).map(com.example.capstone.event.guidance.dto.response.GuidanceResponse::from).orElse(null));
    }

    @Transactional(readOnly = true)
    public Long checkEvent(Long id) { return event(id, false).getSession().getId(); }

    @Transactional(readOnly = true)
    public void checkSituationAccess(Long id) { event(id, false).requireDistressConfirmation(); }

    @Transactional
    public Job begin(Long eventId, AiInputKind kind, String text, String filename, Long offset) {
        ObservationEvent event = event(eventId, true);
        if (!kind.isFeedback()) event.requireDistressConfirmation();
        checkGuidanceIdle(eventId);
        // TODO: 인증/보호자 관계 도입 후 외부 처리 전에 접근 권한을 검증한다.
        if (kind.isFeedback() && feedbacks.existsByEvent_Id(eventId)) throw conflict("이미 피드백이 저장된 사건입니다.");
        if (event.getLatestAiAttempt() != null && event.getLatestAiAttempt().getStatus() == EventAiRecord.Status.PROCESSING)
            throw conflict("이미 STT·LLM 처리가 진행 중입니다.");
        if (kind == AiInputKind.INCIDENT_AUDIO && event.getIncidentInput() != null)
            throw conflict("이미 사건 녹음이 등록되어 있습니다.");
        long version = event.contextVersion() + (kind.isFeedback() ? 0 : 1);
        EventAiRecord record = records.save(EventAiRecord.start(event, kind, text, filename, offset, version));
        event.startAiAttempt(record);
        return job(record);
    }

    @Transactional
    public void transcribed(Long recordId, JsonNode transcription) {
        EventAiRecord record = active(recordId);
        Long sessionId = record.getKind() == AiInputKind.INCIDENT_AUDIO ? record.getEvent().getSession().getId() : null;
        AiValidation.transcription(transcription, sessionId, sessionId == null ? 0 : record.getClipStartOffsetMs());
        record.transcribed(transcription);
        if (record.getKind() == AiInputKind.GUARDIAN_AUDIO) record.getEvent().updateContext(record.getTranscriptText());
    }

    @Transactional(readOnly = true)
    public Job getJob(Long recordId) { return job(records.findById(recordId).orElseThrow()); }

    @Transactional
    public void environmentalAudio(Long recordId, JsonNode result) {
        EventAiRecord record = active(recordId);
        if (record.getKind() != AiInputKind.INCIDENT_AUDIO) throw conflict("사건 당시 녹음에만 환경음을 저장할 수 있습니다.");
        EnvironmentalAudioValidation.validate(result, record.getEvent().getSession().getId(), record.getClipStartOffsetMs(), null);
        record.recordEnvironment(result);
    }

    @Transactional
    public Job prepareSituation(Long recordId) {
        EventAiRecord record = active(recordId);
        Job input = job(record);
        var snapshot = JSON.createObjectNode();
        snapshot.set("incidentTranscript", input.incidentTranscript() == null ? JSON.nullNode() : input.incidentTranscript());
        snapshot.put("guardianContext", input.guardianContext());
        snapshot.set("environmentalAudio", input.environmentalAudio() == null ? JSON.nullNode() : input.environmentalAudio());
        record.recordSituationInput(snapshot);
        return input;
    }

    @Transactional
    public Job retryIncident(Long eventId) {
        ObservationEvent event = event(eventId, true);
        event.requireDistressConfirmation();
        checkGuidanceIdle(eventId);
        if (event.getLatestAiAttempt() != null && event.getLatestAiAttempt().getStatus() == EventAiRecord.Status.PROCESSING)
            throw conflict("이미 처리가 진행 중입니다.");
        EventAiRecord previous = event.getIncidentInput();
        if (previous == null || previous.getStatus() != EventAiRecord.Status.FAILED)
            throw conflict("실패한 사건 녹음 처리만 재시도할 수 있습니다.");
        EventAiRecord record = records.save(EventAiRecord.start(event, AiInputKind.INCIDENT_AUDIO, null,
                previous.getStoredFilename(), previous.getClipStartOffsetMs(), event.contextVersion() + 1));
        if (previous.getTranscriptionJson() != null) record.transcribed(JSON.readTree(previous.getTranscriptionJson()));
        if (previous.getEnvironmentalAudioJson() != null) {
            JsonNode environmental = JSON.readTree(previous.getEnvironmentalAudioJson());
            if (!"FAILED".equals(environmental.path("status").asString())) record.recordEnvironment(environmental);
        }
        if (record.getEnvironmentalAudioJson() == null) record.awaitEnvironment();
        event.startAiAttempt(record);
        return job(record);
    }

    @Transactional
    public Job retryEnvironment(Long eventId) {
        ObservationEvent event = event(eventId, true);
        event.requireDistressConfirmation();
        checkGuidanceIdle(eventId);
        if (event.getLatestAiAttempt() != null && event.getLatestAiAttempt().getStatus() == EventAiRecord.Status.PROCESSING)
            throw conflict("이미 처리가 진행 중입니다.");
        EventAiRecord previous = event.getIncidentInput();
        if (previous == null || previous.getStoredFilename() == null) throw conflict("사건 녹음이 필요합니다.");
        if (previous.getEnvironmentalAudioJson() != null && !"FAILED".equals(JSON.readTree(previous.getEnvironmentalAudioJson()).path("status").asString()))
            throw conflict("환경음 분석은 누락되거나 실패한 경우에만 재시도할 수 있습니다.");
        EventAiRecord record = records.save(EventAiRecord.start(event, AiInputKind.INCIDENT_AUDIO, null,
                previous.getStoredFilename(), previous.getClipStartOffsetMs(), event.contextVersion() + 1));
        if (previous.getTranscriptionJson() != null) record.transcribed(JSON.readTree(previous.getTranscriptionJson()));
        record.awaitEnvironment();
        event.startAiAttempt(record);
        return job(record);
    }

    @Transactional
    public void completeSituation(Long recordId, JsonNode result) {
        EventAiRecord record = active(recordId);
        Job job = job(record);
        AiValidation.situation(result, job.incidentTranscript(), job.guardianContext(), job.environmentalAudio());
        record.completeSituation(result);
        record.getEvent().applySituation(record);
    }

    @Transactional
    public void confirm(Long eventId, Long situationId, boolean matches) {
        ObservationEvent event = event(eventId, true);
        event.requireDistressConfirmation();
        checkGuidanceIdle(eventId);
        EventAiRecord situation = event.getCurrentSituation();
        if (situation == null || !situation.getId().equals(situationId)
                || !Objects.equals(situation.getContextVersion(), event.contextVersion()))
            throw conflict("현재 상황 추정 결과를 확인해야 합니다.");
        if (matches && Boolean.TRUE.equals(situation.getInsufficientInformation()))
            throw conflict("정보가 부족한 상황은 먼저 보호자 설명으로 보완해주세요.");
        situation.confirm(matches);
        event.finishSituationConfirmation(matches);
    }

    @Transactional
    public void fail(Long recordId, String failureCode) {
        EventAiRecord record = records.findById(recordId).orElseThrow();
        if (record.getStatus() == EventAiRecord.Status.PROCESSING) {
            record.fail(failureCode);
            record.getEvent().restoreAiFailure(record);
        }
    }

    private EventAiRecord active(Long recordId) {
        EventAiRecord record = records.findById(recordId).orElseThrow();
        ObservationEvent event = event(record.getEvent().getId(), true);
        if (record.getStatus() != EventAiRecord.Status.PROCESSING || event.getLatestAiAttempt() == null
                || !event.getLatestAiAttempt().getId().equals(recordId)) throw conflict("현재 처리 중인 작업이 아닙니다.");
        return record;
    }

    private Job job(EventAiRecord record) {
        ObservationEvent event = record.getEvent();
        EventAiRecord incident = event.getIncidentInput();
        JsonNode transcript = incident == null || incident.getTranscriptionJson() == null ? null : JSON.readTree(incident.getTranscriptionJson());
        JsonNode environmental = incident == null || incident.getEnvironmentalAudioJson() == null ? null : JSON.readTree(incident.getEnvironmentalAudioJson());
        return new Job(record.getId(), event.getId(), event.getSession().getId(), record.getKind(),
                record.getStoredFilename(), record.getClipStartOffsetMs(), transcript, event.getGuardianContext(), environmental);
    }

    private ObservationEvent event(Long id, boolean lock) {
        return (lock ? events.findByIdForUpdate(id) : events.findById(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건이 존재하지 않습니다."));
    }
    private ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
    private void checkGuidanceIdle(Long eventId) {
        if (guidanceRuns.existsByEvent_IdAndStatus(eventId,
                com.example.capstone.event.guidance.entity.GuidanceGeneration.Status.PROCESSING))
            throw conflict("안내 생성 중에는 상황을 변경할 수 없습니다.");
    }
    public record Job(Long id, Long eventId, Long sessionId, AiInputKind kind, String filename,
                      Long offset, JsonNode incidentTranscript, String guardianContext, JsonNode environmentalAudio) { }
}
