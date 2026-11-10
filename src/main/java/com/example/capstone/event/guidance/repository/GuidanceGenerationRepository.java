package com.example.capstone.event.guidance.repository;

import com.example.capstone.event.guidance.entity.GuidanceGeneration;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface GuidanceGenerationRepository extends JpaRepository<GuidanceGeneration, Long> {
    boolean existsByEvent_IdAndStatus(Long eventId, GuidanceGeneration.Status status);
    Optional<GuidanceGeneration> findFirstByEvent_IdOrderByIdDesc(Long eventId);
}
