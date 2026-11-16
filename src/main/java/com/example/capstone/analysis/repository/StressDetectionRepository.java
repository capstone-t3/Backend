package com.example.capstone.analysis.repository;

import com.example.capstone.analysis.entity.StressDetection;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import java.util.*;

public interface StressDetectionRepository extends JpaRepository<StressDetection, Long> {
    Optional<StressDetection> findByResultId(String resultId);
    List<StressDetection> findByEvent_Session_IdAndCaptureStatusOrderByIdAsc(Long sessionId, StressDetection.CaptureStatus status, Pageable page);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from StressDetection d where d.id = :id")
    Optional<StressDetection> findLockedById(@org.springframework.data.repository.query.Param("id") Long id);
}
