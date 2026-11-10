"""Actual local-model smoke test; outputs are candidates, not accuracy validation."""
import argparse
import json
from pathlib import Path
import tempfile
import wave
import subprocess
import imageio_ffmpeg
from yamnet_analysis import analyze, decode_audio, load_model, AnalysisError


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--audio", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.output.exists():
        parser.error("output exists")
    model, labels = load_model()
    loader = lambda: (model, labels)
    sample = analyze(args.audio, "standalone", 30000, model_loader=loader)
    assert sample["status"] == "ANALYZED" and sample["candidates"]
    with tempfile.TemporaryDirectory() as directory:
        formats = {}
        for extension, codec in (("webm", "libopus"), ("mp3", "libmp3lame"), ("m4a", "aac")):
            target = Path(directory) / ("sample." + extension)
            subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-v", "error", "-i", str(args.audio),
                            "-c:a", codec, str(target)], check=True, timeout=60)
            analysis = analyze(target, model_loader=loader)
            assert analysis["status"] == "ANALYZED" and analysis["candidates"]
            formats[extension] = {"status": analysis["status"], "candidateCount": len(analysis["candidates"])}
        silence_file = Path(directory) / "silence.wav"
        with wave.open(str(silence_file), "wb") as output:
            output.setnchannels(1)
            output.setsampwidth(2)
            output.setframerate(16000)
            output.writeframes(b"\0\0" * 48000)
        silence = analyze(silence_file, model_loader=loader)
        assert silence["status"] == "SILENCE" and not silence["candidates"]
        invalid = Path(directory) / "invalid.wav"
        invalid.write_bytes(b"not an audio file")
        try:
            analyze(invalid, model_loader=loader)
            raise AssertionError("corrupt audio was accepted")
        except AnalysisError as error:
            assert error.code == "DECODE_FAILED"
        # Decode a non-16k stereo recording through the same upload-compatible decoder.
        stereo_file = Path(directory) / "stereo.wav"
        with wave.open(str(stereo_file), "wb") as output:
            output.setnchannels(2)
            output.setsampwidth(2)
            output.setframerate(44100)
            output.writeframes(b"\0\0\0\0" * 44100)
        assert len(decode_audio(stereo_file)) == 16000
    args.output.write_text(json.dumps({"sample": sample, "silence": silence,
                          "corruptAudio": {"status": "FAILED", "failureCode": "DECODE_FAILED"},
                          "stereo44100Resampling": "PASSED", "compressedFormats": formats}, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"sampleStatus": sample["status"], "candidateCount": len(sample["candidates"]),
                      "silenceStatus": silence["status"], "corruptAudio": "DECODE_FAILED"}))


if __name__ == "__main__":
    main()
