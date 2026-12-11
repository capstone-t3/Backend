"""하이라이트 1개 선택기 (순수 계산, 표준 라이브러리만 사용 -> TensorFlow .venv 없이 아무 Python 3으로 실행 가능).

입력: 저장된 분석 결과 3종 (transcriptionJson, environmentalAudioJson, resultJson). 시간은 모두 세션 기준 ms.
      어느 것이든 None(결과 없음) 이거나 status 가 실패여도 동작한다.
출력: {"status": "OK" | "FALLBACK_BEFORE_DETECTION", "highlight": {startOffsetMs, endOffsetMs, reasons[]}}

클립 범위: 호출하는 쪽이 clip_start/clip_end 를 명시하는 것을 권장한다.
      clip_end = min(선언된 녹음 끝(EventAiRecord: clipStartOffsetMs + recordingEndedAt - recordingStartedAt), 실제 오디오 끝).
      버퍼 유실로 실제 오디오가 더 짧으면 선언된 끝 기준 '감지 직전' 구간에는 재생할 소리가 없기 때문이다.
      생략하면 전사/환경음 JSON 의 clipStart/EndOffsetMs(각자 디코딩한 실제 오디오 길이)로 추론하며, 서로 다르면 겹치는 범위를 쓴다.

우선순위: 1) 상황 근거 발화(LLM evidence 인용이 걸쳐 있는 STT segment)  2) 울음/비명 등 소리 후보(+ LLM이 근거로 든 소리)
          3) 주변 발화(구간 확장용, 점수 없음)  4) 감지 직전(근거가 없을 때 대체)
※ 숫자(마진, 최대 길이, 감지 직전 길이, 가중치, 소리 클래스, 점수 기준)는 모두 임시값. 팀/교수님과 정한 뒤 바꿀 것.
※ YAMNet 점수는 확률이 아니고 화자는 항상 UNKNOWN. 화면 문구는 '후보', '단서'로 쓸 것.
CLI: python highlight.py < input.json
     stdin(UTF-8) {"transcription", "environmentalAudio", "result", "clipStart", "clipEnd"} -> stdout 결과 JSON 한 줄(ASCII 이스케이프).
     세 JSON 은 객체 권장(문자열이면 파싱해 준다), 없으면 null. clipStart/clipEnd 가 null 이면 JSON 에서 추론.
     종료 코드: 0 성공, 2 입력 오류(메시지는 stderr).
※ 동점이면 감지 시각(클립 끝)에 더 가까운 묶음을 고른다. 같은 인용이 여러 곳에 있으면 모두 근거로 보고 이 규칙으로 고른다.
"""
import json
import re
import sys

CFG = {
    "margin_ms": 2000,
    "max_len_ms": 20000,
    "context_gap_ms": 3000,
    "tail_ms": 10000,
    "min_sound_score": 0.3,
    "min_quote_chars": 2,        # 공백/문장부호 제외 글자 수가 이보다 짧은 인용은 오매칭 위험이 커서 무시
    "w_evidence": 4.0,
    "w_sound": 3.0,
    "w_sound_cited": 1.0,        # LLM이 ENVIRONMENTAL_AUDIO 근거로 든 소리에 더하는 가중치
    "sound_classes": {"Crying, sobbing": "울음", "Baby cry, infant cry": "울음", "Whimper": "울음",
                      "Screaming": "비명", "Shout": "고함", "Yell": "고함", "Wail, moan": "울음"},  # 실제 클래스 맵과 대조 필요
    "context_sound_classes": {"Music": "음악", "Singing": "노래", "Car": "자동차",
                              "Vehicle": "차량", "Car passing by": "차량 통과",
                              "Motor vehicle (road)": "도로 차량", "Engine": "엔진"},
}

_PUNCT = re.compile(r"[\.,!?~…'\"]+")
_SPACE = re.compile(r"\s+")


def _norm(s):
    """서버 검증(quote in 원문 text)과 같게 비교하려고 띄어쓰기는 유지한다. 문장부호는 공백으로 바꿔 단어가 붙지 않게 한다."""
    return _SPACE.sub(" ", _PUNCT.sub(" ", s or "")).strip()


def _is_ms(v):
    return isinstance(v, int) and not isinstance(v, bool)


def _span_ok(item, clip_start, clip_end):
    """시각이 정수이고 길이가 있으며 클립과 겹치는지."""
    s, e = item.get("startOffsetMs"), item.get("endOffsetMs")
    return _is_ms(s) and _is_ms(e) and e > s and e > clip_start and s < clip_end


def _clip_range(trans, env, clip_start, clip_end):
    starts = [d.get("clipStartOffsetMs") for d in (trans, env) if d and _is_ms(d.get("clipStartOffsetMs"))]
    ends = [d.get("clipEndOffsetMs") for d in (trans, env) if d and _is_ms(d.get("clipEndOffsetMs"))]
    if clip_start is None and starts:
        clip_start = max(starts)
    if clip_end is None and ends:
        clip_end = min(ends)
    if clip_start is None or clip_end is None:
        raise ValueError("클립 범위를 알 수 없습니다: clip_start/clip_end 를 직접 넘기세요")
    if not (_is_ms(clip_start) and _is_ms(clip_end)) or clip_end <= clip_start:
        raise ValueError("클립 범위가 올바르지 않습니다")
    return clip_start, clip_end


def _segments(trans, clip_start, clip_end):
    if not trans or trans.get("status") != "TRANSCRIBED":
        return []
    return [s for s in (trans.get("segments") or []) if isinstance(s, dict) and _span_ok(s, clip_start, clip_end)]


def _evidence(result):
    """(발화 인용 목록, 소리 인용(className) 집합). insufficientInformation 이거나 결과가 없으면 비어 있음."""
    if not result or result.get("insufficientInformation"):
        return [], set()
    speech, sound = [], set()
    for e in result.get("evidence") or []:
        q = e.get("quote") if isinstance(e, dict) else None
        if not isinstance(q, str) or not q.strip():
            continue
        if e.get("source") == "INCIDENT_TRANSCRIPT":
            speech.append(_norm(q))
        elif e.get("source") == "ENVIRONMENTAL_AUDIO":
            sound.add(q.strip())          # className 원문: 발화로 취급하지 않는다
    return speech, sound


def _speech_anchors(segs, quotes, cfg):
    """segment 를 공백 하나로 이어 붙인 텍스트에서 인용을 찾는다.
    일부만 인용하거나 두 segment 에 걸친 인용은 잡히고, 공백을 넘어 단어 경계에 우연히 걸치는 매칭은 생기지 않는다."""
    parts, joined = [], ""
    for i, s in enumerate(segs):
        t = _norm(s.get("text"))
        if not t:
            continue
        if joined:
            joined += " "
        parts.append((len(joined), len(joined) + len(t), i))
        joined += t
    hit = set()
    for q in quotes:
        if len(q.replace(" ", "")) < cfg["min_quote_chars"]:
            continue
        k = joined.find(q)
        while k != -1:
            for a, b, i in parts:
                if a < k + len(q) and b > k:
                    hit.add(i)
            k = joined.find(q, k + 1)
    return [{"type": "EVIDENCE_SPEECH", "start": segs[i]["startOffsetMs"], "end": segs[i]["endOffsetMs"],
             "w": cfg["w_evidence"], "label": "상황 근거 발화"} for i in sorted(hit)]


def _sound_anchors(env, cited, cfg, clip_start, clip_end):
    if not env or env.get("status") != "ANALYZED":
        return []
    out = []
    for c in env.get("candidates") or []:
        if not isinstance(c, dict) or not _span_ok(c, clip_start, clip_end):
            continue
        cls, score = c.get("className"), c.get("score")
        if not isinstance(score, (int, float)) or isinstance(score, bool):
            continue                       # 점수가 없거나 잘못된 후보 하나 때문에 전체가 실패하지 않게 건너뛴다
        is_cited = cls in cited
        primary = cls in cfg["sound_classes"]
        context = cls in cfg["context_sound_classes"]
        if ((primary or context) and score >= cfg["min_sound_score"]) or is_cited:
            kind = cfg["sound_classes"].get(cls) or cfg["context_sound_classes"].get(cls)
            out.append({"type": "SOUND_CANDIDATE", "start": c["startOffsetMs"], "end": c["endOffsetMs"],
                        "w": (cfg["w_sound"] if primary or is_cited else 0.5) * score
                        + (cfg["w_sound_cited"] if is_cited else 0.0),
                        "score": score, "className": cls, "cited": is_cited,
                        "label": f"{kind}소리 후보" if kind else "소리 후보"})
    return out


def _fallback(clip_start, clip_end, cfg):
    s = max(clip_start, clip_end - cfg["tail_ms"])      # 클립이 짧아도 클립 시작 밖으로 나가지 않음
    return {"status": "FALLBACK_BEFORE_DETECTION", "highlight": {
        "startOffsetMs": s, "endOffsetMs": clip_end,
        "reasons": [{"type": "BEFORE_DETECTION", "label": "감지 직전", "startOffsetMs": s, "endOffsetMs": clip_end}]}}


def select(trans, env, result, clip_start=None, clip_end=None, cfg=None):
    cfg = {**CFG, **(cfg or {})}
    clip_start, clip_end = _clip_range(trans, env, clip_start, clip_end)

    segs = _segments(trans, clip_start, clip_end)
    quotes, cited = _evidence(result)
    sounds = _sound_anchors(env, cited, cfg, clip_start, clip_end)
    ambient = [sound for sound in sounds
               if not sound["cited"] and sound["className"] in cfg["context_sound_classes"]]
    anchors = _speech_anchors(segs, quotes, cfg) + [sound for sound in sounds if sound not in ambient]
    if not anchors:
        anchors, ambient = ambient, []
    if not anchors:
        return _fallback(clip_start, clip_end, cfg)

    anchors.sort(key=lambda a: a["start"])
    clusters = []
    for a in anchors:
        lo, hi = a["start"] - cfg["margin_ms"], a["end"] + cfg["margin_ms"]
        if clusters and lo <= clusters[-1]["hi"]:
            clusters[-1]["hi"] = max(clusters[-1]["hi"], hi)
            clusters[-1]["a"].append(a)
        else:
            clusters.append({"lo": lo, "hi": hi, "a": [a]})
    best = max(clusters, key=lambda c: (round(sum(x["w"] for x in c["a"]), 9), c["hi"]))
    lo, hi, members = best["lo"], best["hi"], list(best["a"])

    for s in segs:      # 맥락: 붙어 있는 발화
        if s["endOffsetMs"] >= lo - cfg["context_gap_ms"] and s["startOffsetMs"] <= hi + cfg["context_gap_ms"]:
            if not any(m["type"] == "EVIDENCE_SPEECH" and m["start"] == s["startOffsetMs"] for m in members):
                members.append({"type": "NEARBY_SPEECH", "start": s["startOffsetMs"], "end": s["endOffsetMs"], "w": 0.0, "label": "주변 발화"})
    lo = min(lo, min(m["start"] for m in members))
    hi = max(hi, max(m["end"] for m in members))

    if hi - lo > cfg["max_len_ms"]:
        top = max(best["a"], key=lambda x: x["w"])
        c = (top["start"] + top["end"]) // 2
        lo, hi = c - cfg["max_len_ms"] // 2, c + cfg["max_len_ms"] // 2
        if top["start"] < lo:
            lo, hi = top["start"], top["start"] + cfg["max_len_ms"]
    lo, hi = max(lo, clip_start), min(hi, clip_end)
    if hi - lo > cfg["max_len_ms"]:
        hi = lo + cfg["max_len_ms"]
    if hi <= lo:                           # 방어: 재생할 수 없는 구간은 내보내지 않는다
        return _fallback(clip_start, clip_end, cfg)

    reasons = []
    members.extend(sound for sound in ambient if sound["end"] > lo and sound["start"] < hi)
    for m in sorted(members, key=lambda m: m["start"]):
        if m["end"] > lo and m["start"] < hi:
            r = {"type": m["type"], "label": m["label"], "startOffsetMs": max(m["start"], lo), "endOffsetMs": min(m["end"], hi)}
            if m["type"] == "SOUND_CANDIDATE":
                r.update(className=m["className"], score=m["score"], citedByLlm=m["cited"])
            reasons.append(r)
    return {"status": "OK", "highlight": {"startOffsetMs": lo, "endOffsetMs": hi, "reasons": reasons}}


def _load(v, name):
    """DB 컬럼 문자열을 그대로 넘겨도 동작하게 한다. 객체/None 이 아니면 입력 오류."""
    if isinstance(v, str):
        try:
            v = json.loads(v)
        except ValueError:
            raise ValueError(f"{name} 이(가) 올바른 JSON 이 아닙니다")
    if v is not None and not isinstance(v, dict):
        raise ValueError(f"{name} 은(는) 객체 또는 null 이어야 합니다")
    return v


def main(stdin=None, stdout=None, stderr=None):
    if stderr is None:      # 오류 메시지(한글)도 Windows 기본 인코딩(cp949)이 아닌 UTF-8 로 내보낸다
        sys.stderr.reconfigure(encoding="utf-8")
    stdin, stdout, stderr = stdin or sys.stdin.buffer, stdout or sys.stdout, stderr or sys.stderr
    try:
        raw = stdin.read()
        if isinstance(raw, bytes):
            raw = raw.decode("utf-8-sig")   # Windows 기본 인코딩(cp949)에 영향받지 않게 직접 디코딩, BOM 허용
        try:
            req = json.loads(raw)
        except ValueError:
            raise ValueError("stdin 이 올바른 JSON 이 아닙니다")
        if not isinstance(req, dict):
            raise ValueError("stdin 은 JSON 객체여야 합니다")
        out = select(_load(req.get("transcription"), "transcription"),
                     _load(req.get("environmentalAudio"), "environmentalAudio"),
                     _load(req.get("result"), "result"),
                     req.get("clipStart"), req.get("clipEnd"))
    except ValueError as e:
        print(f"highlight: {e}", file=stderr)
        return 2
    stdout.write(json.dumps(out) + "\n")   # ensure_ascii 기본값: 호출 측 인코딩 설정과 무관하게 안전
    stdout.flush()
    return 0


if __name__ == "__main__":
    sys.exit(main())
