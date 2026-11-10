package com.example.capstone.event.guidance.service;

import com.example.capstone.child.dto.response.ChildProfileResponse;
import com.example.capstone.event.ai.entity.EventAiRecord;
import com.example.capstone.event.entity.*;
import com.example.capstone.event.guidance.entity.*;
import com.example.capstone.event.guidance.repository.*;
import com.example.capstone.event.guidance.dto.response.GuidanceResponse;
import com.example.capstone.event.repository.ObservationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class GuidanceGenerationStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ObservationEventRepository events;
    private final EventGuidanceRepository guidances;
    private final GuidanceGenerationRepository runs;

    public static String profileSnapshot(ObservationEvent event) {
        return JSON.valueToTree(ChildProfileResponse.from(event.getSession().getChild())).toString();
    }

    private JsonNode input(ObservationEvent event) {
        var result = JSON.createObjectNode().put("situationId", event.getCurrentSituation().getId())
                .put("contextVersion", event.contextVersion());
        result.set("childProfile", JSON.readTree(profileSnapshot(event)));
        var situation = event.getCurrentSituation();
        var confirmed = result.putObject("confirmedSituation").put("title", situation.getTitle()).put("detail", situation.getDetail());
        confirmed.put("guardianContext", event.getGuardianContext());
        result.set("situationAnalysis", JSON.readTree(situation.getResultJson()));
        if (event.getIncidentInput() != null && event.getIncidentInput().getTranscriptionJson() != null)
            result.set("incidentTranscript", JSON.readTree(event.getIncidentInput().getTranscriptionJson()));
        else result.putNull("incidentTranscript");
        if (event.getIncidentInput() != null && event.getIncidentInput().getEnvironmentalAudioJson() != null)
            result.set("environmentalAudio", JSON.readTree(event.getIncidentInput().getEnvironmentalAudioJson()));
        else result.putNull("environmentalAudio");
        var experts = result.putArray("expertInstructions");
        var methods = event.getSession().getChild().getSupportMethods();
        for (int index = 0; index < methods.size(); index++) {
            var method = methods.get(index);
            if (Boolean.TRUE.equals(method.getExpertRecommended())) {
                experts.addObject().put("referenceId", "SUPPORT_" + index).put("method", method.getMethod())
                        .put("applicableSituation", method.getApplicableSituation());
            }
        }
        return result;
    }

    @Transactional
    public Job begin(Long eventId) {
        return begin(eventId, false);
    }

    @Transactional
    public Job begin(Long eventId, boolean regenerate) {
        ObservationEvent event = event(eventId);
        requireConfirmed(event);
        if (event.getStatus() == EventStatus.CLOSED || runs.existsByEvent_IdAndStatus(eventId, GuidanceGeneration.Status.PROCESSING)
                || event.getLatestAiAttempt() != null && event.getLatestAiAttempt().getStatus() == EventAiRecord.Status.PROCESSING)
            throw conflict("종료된 사건이거나 다른 처리가 진행 중입니다.");
        JsonNode input = input(event);
        if (!regenerate && guidances.findByEvent_Id(eventId).filter(value -> value.matchesContext(event)
                && profileSnapshot(event).equals(value.getProfileSnapshot())).isPresent())
            throw conflict("현재 상황과 프로필에 대한 안내가 이미 저장되어 있습니다.");
        String previous = guidances.findByEvent_Id(eventId).map(GuidanceResponse::from)
                .map(value -> JSON.<JsonNode>valueToTree(value).toString()).orElse(null);
        GuidanceGeneration run = runs.save(GuidanceGeneration.start(event, input.toString(), previous));
        event.startGuidance();
        return new Job(run.getId(), eventId, input);
    }

    @Transactional
    public GuidanceResponse complete(Long runId, JsonNode result) {
        GuidanceGeneration run = runs.findById(runId).orElseThrow();
        ObservationEvent event = event(run.getEvent().getId());
        if (run.getStatus() != GuidanceGeneration.Status.PROCESSING) throw conflict("현재 생성 중인 요청이 아닙니다.");
        requireConfirmed(event);
        if (!input(event).toString().equals(run.getInputJson())) throw conflict("생성 중 상황 또는 프로필이 변경되었습니다. 다시 요청해주세요.");
        JsonNode input = JSON.readTree(run.getInputJson());
        EventGuidance replacement;
        try { replacement = GuidanceResultParser.parse(event, input, result); }
        catch (IllegalArgumentException exception) { throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "안내 출처 형식이 올바르지 않습니다."); }
        EventGuidance saved = guidances.findByEvent_Id(event.getId()).orElse(null);
        if (saved == null) saved = guidances.save(replacement);
        else saved.replaceWith(replacement);
        saved.recordGeneration(input.path("childProfile").toString(), result.path("summary").asString(), result.path("questions").toString());
        run.complete(result.toString());
        event.finishGuidance(saved.getStatus() == GuidanceStatus.READY);
        guidances.flush();
        return GuidanceResponse.from(saved);
    }

    @Transactional
    public void fail(Long runId, String code) {
        fail(runId, code, null);
    }

    @Transactional
    public void fail(Long runId, String code, JsonNode result) {
        GuidanceGeneration run = runs.findById(runId).orElseThrow();
        ObservationEvent event = event(run.getEvent().getId());
        if (run.getStatus() == GuidanceGeneration.Status.PROCESSING) {
            if (result != null) run.recordRejectedResult(result.toString());
            run.fail(code);
            event.failGuidance(run.getPreviousEventStatus());
        }
    }

    @Transactional(readOnly = true)
    public GenerationResponse latest(Long eventId) {
        if (!events.existsById(eventId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건이 존재하지 않습니다.");
        GuidanceGeneration run = runs.findFirstByEvent_IdOrderByIdDesc(eventId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "안내 생성 요청이 없습니다."));
        return new GenerationResponse(run.getId(), run.getStatus(), run.getFailureCode(), run.getCreatedAt(), run.getCompletedAt());
    }

    private ObservationEvent event(Long id) {
        return events.findByIdForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 사건이 존재하지 않습니다."));
    }
    private void requireConfirmed(ObservationEvent event) {
        // TODO: 인증/아동-보호자 관계 연결 후 유료 처리 이전에 권한 검증.
        event.requireDistressConfirmation();
        var situation = event.getCurrentSituation();
        if (situation == null || situation.getContextVersion() != event.contextVersion()
                || situation.getConfirmation() != EventAiRecord.Match.MATCHED || Boolean.TRUE.equals(situation.getInsufficientInformation()))
            throw conflict("현재 상황에 대한 보호자 확인이 필요합니다.");
    }
    private ResponseStatusException conflict(String reason) { return new ResponseStatusException(HttpStatus.CONFLICT, reason); }
    public record Job(Long id, Long eventId, JsonNode input) { }
    public record GenerationResponse(Long id, GuidanceGeneration.Status status, String failureCode,
                                     java.time.Instant createdAt, java.time.Instant completedAt) { }
}
