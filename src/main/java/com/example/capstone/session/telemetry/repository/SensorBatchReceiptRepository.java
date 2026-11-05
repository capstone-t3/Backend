package com.example.capstone.session.telemetry.repository;

import com.example.capstone.session.telemetry.entity.SensorBatchReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface SensorBatchReceiptRepository extends JpaRepository<SensorBatchReceipt, Long> {
    Optional<SensorBatchReceipt> findFirstByObservationSession_IdOrderByReceivedAtDescIdDesc(Long sessionId);
}
