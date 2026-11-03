package com.example.capstone.event.feedback.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

@Component
public class FeedbackAudioFiles {

    private static final Set<String> EXTENSIONS = Set.of("wav", "mp3", "m4a", "mp4", "mpeg", "mpga", "webm");

    public StoredAudio store(MultipartFile file) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "녹음 파일이 비어 있습니다.");
        }
        if (file.getSize() >= 25_000_000) {
            throw new ResponseStatusException(HttpStatus.valueOf(413), "녹음 파일은 25 MB 미만이어야 합니다.");
        }
        String original = file.getOriginalFilename();
        String extension = original == null || !original.contains(".") ? ""
                : original.substring(original.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(extension)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 녹음 형식입니다.");
        }
        Path directory = null;
        try {
            directory = Files.createTempDirectory("event-feedback-audio-");
            Path target = directory.resolve("recording." + extension);
            file.transferTo(target);
            if (Files.size(target) >= 25_000_000) {
                throw new ResponseStatusException(HttpStatus.valueOf(413), "녹음 파일은 25 MB 미만이어야 합니다.");
            }
            return new StoredAudio(target);
        } catch (IOException | RuntimeException exception) {
            if (directory != null) {
                new StoredAudio(directory.resolve("recording." + extension)).close();
            }
            if (exception instanceof ResponseStatusException statusException) {
                throw statusException;
            }
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "녹음 파일 저장에 실패했습니다.");
        }
    }

    public record StoredAudio(Path path) implements AutoCloseable {
        @Override
        public void close() {
            try {
                Files.deleteIfExists(path);
                Files.deleteIfExists(path.getParent());
            } catch (IOException exception) {
                // 성공 응답이 나간 뒤 재시도를 유발하지 않도록 정리 실패를 별도로 기록한다.
                org.slf4j.LoggerFactory.getLogger(FeedbackAudioFiles.class).warn("Feedback temporary audio cleanup failed");
            }
        }
    }
}
