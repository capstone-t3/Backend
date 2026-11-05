package com.example.capstone.event.ai.repository;

import com.example.capstone.event.ai.entity.EventAiRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventAiRecordRepository extends JpaRepository<EventAiRecord, Long> {
}
