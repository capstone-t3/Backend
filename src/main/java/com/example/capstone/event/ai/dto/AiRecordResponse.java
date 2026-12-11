package com.example.capstone.event.ai.dto;

import com.example.capstone.event.ai.entity.EventAiRecord;
import lombok.AllArgsConstructor;
import lombok.Getter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

@Getter
@AllArgsConstructor
public class AiRecordResponse {
    private final Long id;
    private final String inputKind;
    private final EventAiRecord.Status status;
    private final String stage;
    private final String failureCode;
    private final Long clipStartOffsetMs;
    private final String sourceText;
    private final String transcript;
    private final JsonNode transcription;
    private final String title;
    private final String detail;
    private final GuardianSummary guardianSummary;
    private final JsonNode aiResult;
    private final JsonNode audioHighlight;
    private final Boolean insufficientInformation;
    private final String insufficiencyReason;
    private final EventAiRecord.Match confirmation;
    private final Instant confirmedAt;
    private final boolean current;
    private final JsonNode environmentalAudio;
    private final JsonNode situationInput;
    private final Instant recordingStartedAt;
    private final Instant recordingEndedAt;
    private final Instant uploadedAt;
    private final Instant processingStartedAt;
    private final Boolean declaredWindowComplete;

    private static final Pattern TECHNICAL = Pattern.compile(
            "\\b(?:UNKNOWN|YAMNet|STT|className|startOffsetMs|endOffsetMs)\\b|"
                    + "\\d\\s*(?:ms\\b|밀리초)|\\d{1,2}:\\d{2}(?::\\d{2})?", Pattern.CASE_INSENSITIVE);
    private static final Pattern ASSUMPTIVE_TITLE = Pattern.compile("실랑이|다툼|떼쓰기|대립|갈등");

    public static AiRecordResponse from(EventAiRecord record, long contextVersion) {
        if (record == null) return null;
        JsonMapper mapper = JsonMapper.builder().build();
        JsonNode result = record.getResultJson() == null ? null : mapper.readTree(record.getResultJson());
        boolean highlight = "HIGHLIGHT".equals(record.getStage());
        JsonNode input = record.getSituationInputJson() == null ? null : mapper.readTree(record.getSituationInputJson());
        GuardianSummary summary = record.getTitle() == null || result == null ? null : summary(record, result, input);
        return new AiRecordResponse(record.getId(), record.getKind().name(), record.getStatus(), record.getStage(),
                record.getFailureCode(), record.getClipStartOffsetMs(), record.getSourceText(), record.getTranscriptText(),
                record.getTranscriptionJson() == null ? null : mapper.readTree(record.getTranscriptionJson()),
                summary == null ? record.getTitle() : summary.title(), summary == null ? record.getDetail() : summary.observed(),
                summary, highlight ? null : result, highlight ? forListening(result) : null,
                record.getInsufficientInformation(), summary == null ? record.getInsufficiencyReason() : summary.insufficiencyReason(),
                record.getConfirmation(), record.getConfirmedAt(),
                record.getContextVersion() != null && record.getContextVersion() == contextVersion,
                record.getEnvironmentalAudioJson() == null ? null : mapper.readTree(record.getEnvironmentalAudioJson()),
                input,
                record.getRecordingStartedAt(), record.getRecordingEndedAt(), record.getUploadedAt(),
                record.getProcessingStartedAt(), record.getDeclaredWindowComplete());
    }

    private static GuardianSummary summary(EventAiRecord record, JsonNode result, JsonNode input) {
        JsonNode candidates = input == null ? null : input.path("environmentalAudio").path("candidates");
        String title = plain(record.getTitle(), "녹음에서 확인한 내용", 40, candidates);
        if (ASSUMPTIVE_TITLE.matcher(title).find()) title = "녹음에서 확인한 내용";
        String detail = plain(record.getDetail(), "녹음에서 오간 말이나 행동을 다시 확인해 주세요.", 200, candidates);
        String question = plain(text(result, "confirmationQuestion"), "이 장면에서 어떤 일이 있었나요?", 100, candidates);
        if (question == null && (Boolean.TRUE.equals(record.getInsufficientInformation())
                || !result.has("confirmationQuestion") && record.getConfirmation() != EventAiRecord.Match.MATCHED)) {
            question = "이 장면에서 어떤 일이 있었나요?";
        }
        String reason = plain(record.getInsufficiencyReason(), "현재 녹음과 설명으로는 상황을 확인하기 어렵습니다.", 150, candidates);
        return new GuardianSummary(title, detail, question, reason);
    }

    private static String text(JsonNode value, String key) {
        return value.path(key).isString() ? value.path(key).asString() : null;
    }

    public RecordingRange getFullRecording() {
        if (!"INCIDENT_AUDIO".equals(inputKind) || clipStartOffsetMs == null) return null;
        long measuredEnd = clipStartOffsetMs;
        for (JsonNode analysis : new JsonNode[]{transcription, environmentalAudio}) {
            if (analysis != null && analysis.path("clipEndOffsetMs").isIntegralNumber()) {
                measuredEnd = Math.max(measuredEnd, analysis.path("clipEndOffsetMs").asLong());
            }
        }
        if (measuredEnd == clipStartOffsetMs && recordingStartedAt != null && recordingEndedAt != null)
            measuredEnd = clipStartOffsetMs + java.time.Duration.between(recordingStartedAt, recordingEndedAt).toMillis();
        return measuredEnd > clipStartOffsetMs ? new RecordingRange(clipStartOffsetMs, measuredEnd) : null;
    }

    private static String plain(String value, String fallback, int limit, JsonNode candidates) {
        if (value == null) return null;
        if (value.isBlank() || value.length() > limit || TECHNICAL.matcher(value).find()) return fallback;
        if (candidates != null) {
            var lower = value.toLowerCase(Locale.ROOT);
            if (candidates.valueStream().map(item -> item.path("className").asString())
                    .anyMatch(name -> !name.isBlank() && lower.contains(name.toLowerCase(Locale.ROOT)))) return fallback;
        }
        return value;
    }

    private static JsonNode forListening(JsonNode raw) {
        if (!(raw instanceof ObjectNode object)) return raw;
        ObjectNode view = object.deepCopy();
        boolean speech = false;
        for (JsonNode reason : view.path("highlight").path("reasons")) {
            if (!(reason instanceof ObjectNode spoken)) continue;
            String type = reason.path("type").asString();
            if ("EVIDENCE_SPEECH".equals(type) || "NEARBY_SPEECH".equals(type)) speech = true;
            spoken.put("label", switch (type) {
                case "EVIDENCE_SPEECH" -> "상황을 이해하는 데 도움이 되는 말이 무엇인지 들어보세요.";
                case "NEARBY_SPEECH" -> "그 말 앞뒤에 어떤 대화가 있었는지 들어보세요.";
                case "SOUND_CANDIDATE" -> "이 장면에 어떤 소리가 함께 들리는지 확인해 보세요.";
                default -> "감지 직전에 어떤 말이나 소리가 있었는지 들어보세요.";
            });
        }
        view.put("listeningPrompt", speech ? "어떤 말이 오갔고 그 앞뒤에 어떤 일이 있었는지 확인해 보세요."
                : "이 장면에서 어떤 말이나 소리가 들리는지 확인해 보세요.");
        return view;
    }

    public record GuardianSummary(String title, String observed,
                                  String confirmationQuestion, String insufficiencyReason) { }
    public record RecordingRange(long startOffsetMs, long endOffsetMs) {}
}
