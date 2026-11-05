package com.example.capstone.event.ai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Component
public class IncidentAudioStorage {
    private final Path root;
    public IncidentAudioStorage(@Value("${app.ai.audio-directory:./data/event-audio}") String directory) {
        root = Path.of(directory).toAbsolutePath().normalize();
    }
    public String save(Path source) {
        String extension = source.getFileName().toString().substring(source.getFileName().toString().lastIndexOf('.'));
        String name = UUID.randomUUID() + extension;
        try {
            Files.createDirectories(root);
            Files.copy(source, root.resolve(name));
            return name;
        } catch (IOException exception) {
            delete(name);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "사건 녹음을 저장하지 못했습니다.");
        }
    }
    public Path resolve(String filename) {
        Path result = root.resolve(filename).normalize();
        if (!root.equals(result.getParent())) throw new IllegalArgumentException("Invalid stored audio name");
        return result;
    }
    public void delete(String filename) {
        try { Files.deleteIfExists(resolve(filename)); }
        catch (IOException exception) { org.slf4j.LoggerFactory.getLogger(getClass()).warn("Incident audio cleanup failed"); }
    }
}
