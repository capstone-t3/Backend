package com.example.capstone.session.telemetry.repository;

import com.example.capstone.session.telemetry.entity.SensorBatchReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface SensorBatchReceiptRepository extends JpaRepository<SensorBatchReceipt, Long> {
    @org.springframework.data.jpa.repository.Query("select (count(b) > 0) from SensorBatchReceipt b where b.observationSession.id = :session "
            + "and b.sourceSessionId = :source and b.subjectId = :subject and b.startOffsetMs <= :offset "
            + "and b.startOffsetMs + b.durationMs >= :offset")
    boolean coversDetection(@org.springframework.data.repository.query.Param("session") Long session,
            @org.springframework.data.repository.query.Param("source") String source,
            @org.springframework.data.repository.query.Param("subject") String subject,
            @org.springframework.data.repository.query.Param("offset") Long offset);
    Optional<SensorBatchReceipt> findFirstByObservationSession_IdOrderByReceivedAtDescIdDesc(Long sessionId);
}
