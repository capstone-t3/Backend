package com.example.capstone.event.ai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class IncidentHighlightSelector {
    private final PythonAiRunner runner;
    private final ObjectMapper mapper;

    public IncidentHighlightSelector(@Value("${app.highlight.python-executable:python}") String python,
            @Value("${app.highlight.script:audio-analysis/highlight_pipeline.py}") String script,
            ObjectMapper mapper) {
        this.runner = new PythonAiRunner(true, python, script, "highlight-v1", 15, mapper);
        this.mapper = mapper;
    }

    public JsonNode select(EventAiStore.Job job) {
        return select(job, null);
    }

    public JsonNode select(EventAiStore.Job job, JsonNode situation) {
        long start = job.offset();
        Long end = job.declaredClipEnd();
        for (JsonNode source : new JsonNode[] {job.incidentTranscript(), job.environmentalAudio()}) {
            if (source != null && source.path("clipEndOffsetMs").isIntegralNumber()) {
                long measured = source.path("clipEndOffsetMs").asLong();
                end = end == null ? measured : Math.min(end, measured);
            }
        }
        if (end == null || end <= start)
            throw new AiProcessingException(422, "HIGHLIGHT_CLIP_UNAVAILABLE", "재생할 수 있는 녹음 구간을 확인하지 못했습니다.");
        var input = mapper.createObjectNode().put("clipStart", start).put("clipEnd", end);
        input.set("transcription", job.incidentTranscript());
        input.set("environmentalAudio", job.environmentalAudio());
        input.set("situation", situation);
        JsonNode result = runner.run(job.eventId(), "HIGHLIGHT", input, null);
        JsonNode highlight = result.path("highlight");
        long from = highlight.path("startOffsetMs").asLong();
        long to = highlight.path("endOffsetMs").asLong();
        String status = result.path("status").asString();
        if ((!status.equals("OK") && !status.equals("FALLBACK_BEFORE_DETECTION"))
                || !highlight.path("startOffsetMs").isIntegralNumber() || !highlight.path("endOffsetMs").isIntegralNumber()
                || from < start || to <= from || to > end || !highlight.path("reasons").isArray()
                || highlight.path("reasons").isEmpty())
            throw new AiProcessingException(502, "HIGHLIGHT_RESULT_INVALID", "하이라이트 결과가 올바르지 않습니다.");
        var response = mapper.createObjectNode().put("status", status);
        response.set("highlight", highlight);
        return response;
    }
}
