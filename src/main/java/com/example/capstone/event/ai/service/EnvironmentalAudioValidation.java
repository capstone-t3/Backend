package com.example.capstone.event.ai.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class EnvironmentalAudioValidation {
    private EnvironmentalAudioValidation() { }
    public static final String SCORE_MEANING = "MODEL_ACTIVATION_NOT_PROBABILITY";

    public static String sha256(Path audio) {
        try (var stream = Files.newInputStream(audio)) {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) digest.update(buffer, 0, count);
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "원본 녹음 식별값을 확인하지 못했습니다.");
        }
    }

    public static JsonNode failed(String code) {
        var result = JsonMapper.builder().build().createObjectNode().put("model", "yamnet/1").put("status", "FAILED")
                .put("failureCode", code).put("scoreMeaning", SCORE_MEANING)
                .put("message", "환경음 분석을 사용할 수 없습니다. STT 전사문과 보호자 설명으로 상황을 확인해 주세요.");
        result.put("diagnosticHint", switch (code) {
            case "DEPENDENCY_UNAVAILABLE", "AI_DEPENDENCY_UNAVAILABLE" -> "YAMNET_PYTHON과 audio-analysis/requirements.txt 설치 여부를 확인해주세요.";
            case "MODEL_UNAVAILABLE" -> "YAMNet 모델 캐시, YAMNET_MODEL_HANDLE, 최초 모델 다운로드 연결을 확인해주세요.";
            case "DECODE_FAILED", "INVALID_AUDIO" -> "녹음 파일의 오디오 트랙과 지원 형식을 확인해주세요.";
            case "HTTP_503", "AI_DISABLED", "AI_SCRIPT_UNAVAILABLE", "AI_PROCESS_START_FAILED", "AI_RESULT_READ_FAILED" -> "환경음 기능 활성화 여부, Python 실행 경로와 스크립트 경로를 확인해주세요.";
            case "HTTP_504", "AI_PROCESS_TIMEOUT" -> "환경음 분석 제한 시간과 모델 초기 로딩 시간을 확인해주세요.";
            default -> "환경음 분석 실패 코드를 확인하고 같은 원본 녹음으로 환경음 분석을 재시도해주세요.";
        });
        result.putArray("candidates");
        return result;
    }

    public static void validate(JsonNode result, Long sessionId, long offsetMs, String expectedHash) {
        check(result != null && result.isObject() && "yamnet/1".equals(result.path("model").asString())
                && SCORE_MEANING.equals(result.path("scoreMeaning").asString()) && result.path("candidates").isArray());
        String status = result.path("status").asString();
        if (status.equals("FAILED")) {
            check(result.path("candidates").isEmpty() && result.path("failureCode").isString()
                    && result.path("failureCode").asString().matches("[A-Z0-9_]{1,64}"));
            return;
        }
        check(status.equals("ANALYZED") || status.equals("SILENCE"));
        check(result.path("failureCode").isNull() && result.path("modelExecuted").isBoolean() && result.path("modelExecuted").asBoolean());
        check(result.path("inputSha256").isString() && result.path("inputSha256").asString().matches("[a-f0-9]{64}"));
        if (expectedHash != null) check(expectedHash.equals(result.path("inputSha256").asString()));
        check("SESSION_RELATIVE".equals(result.path("timebase").asString()) && sessionId.toString().equals(result.path("sessionId").asString()));
        check(result.path("clipStartOffsetMs").isIntegralNumber() && result.path("clipStartOffsetMs").asLong() == offsetMs);
        long end = result.path("clipEndOffsetMs").asLong();
        check(result.path("clipEndOffsetMs").isIntegralNumber() && end > offsetMs && end - offsetMs <= 600_000);
        check(result.path("sampleRateHz").asInt() == 16000 && result.path("windowMs").asInt() == 960 && result.path("hopMs").asInt() == 480);
        check("MAX_OVER_INCLUDED_FRAMES".equals(result.path("scoreAggregation").asString()));
        double threshold = number(result, "candidateThreshold", 0, 1);
        double silenceThreshold = number(result, "silenceThresholdDbfs", -120, -20);
        double rms = number(result, "rmsDbfs", -120, 0.001);
        check(status.equals("SILENCE") == (rms <= silenceThreshold));
        check(result.path("truncated").isBoolean() && result.path("candidates").size() <= 100);
        check(result.path("topKPerFrame").asInt() == 3 && result.path("maxCandidates").asInt() == 100);
        if (status.equals("SILENCE")) check(result.path("candidates").isEmpty() && !result.path("truncated").asBoolean());
        for (JsonNode candidate : result.path("candidates")) {
            check(candidate.path("classIndex").isIntegralNumber() && candidate.path("classIndex").asInt() >= 0 && candidate.path("classIndex").asInt() < 521);
            check(candidate.path("className").isString() && !candidate.path("className").asString().isBlank()
                    && candidate.path("className").asString().length() <= 200);
            check(candidate.path("startOffsetMs").isIntegralNumber() && candidate.path("endOffsetMs").isIntegralNumber());
            long start = candidate.path("startOffsetMs").asLong(), finish = candidate.path("endOffsetMs").asLong();
            check(start >= offsetMs && finish > start && finish <= end && candidate.path("frameCount").isIntegralNumber() && candidate.path("frameCount").asInt() > 0);
            check(number(candidate, "score", 0, 1) >= threshold);
        }
    }

    private static double number(JsonNode node, String key, double minimum, double maximum) {
        check(node.path(key).isNumber());
        double value = node.path(key).asDouble();
        check(Double.isFinite(value) && value >= minimum && value <= maximum);
        return value;
    }
    private static void check(boolean valid) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "환경음 분석 결과가 유효하지 않습니다.");
    }
}
