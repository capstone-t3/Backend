package com.example.capstone.session.telemetry.repository;

import com.example.capstone.session.telemetry.entity.DummyAnalysisReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface DummyAnalysisReceiptRepository extends JpaRepository<DummyAnalysisReceipt, Long> {
    boolean existsByResultId(String resultId);
    Optional<DummyAnalysisReceipt> findFirstByObservationSession_IdOrderByReceivedAtDescIdDesc(Long sessionId);
}
