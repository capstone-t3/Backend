package com.example.capstone.event.ai.repository;

import com.example.capstone.event.ai.entity.EventAiRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import com.example.capstone.event.entity.InitialConfirmation;
import java.util.List;
import java.util.Optional;

public interface EventAiRecordRepository extends JpaRepository<EventAiRecord, Long> {
    @Query("select r.id from EventAiRecord r join r.event e where r.status = :status "
            + "and e.initialConfirmation = :confirmation and e.incidentInput = r order by r.id")
    List<Long> findQueuedIds(@Param("status") EventAiRecord.Status status,
                            @Param("confirmation") InitialConfirmation confirmation, Pageable pageable);

    @Query("select r.event.id from EventAiRecord r where r.id = :id")
    Optional<Long> findEventId(@Param("id") Long id);
}
