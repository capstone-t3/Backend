package com.example.capstone.event.guidance.repository;

import com.example.capstone.event.guidance.entity.EventGuidance;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EventGuidanceRepository extends JpaRepository<EventGuidance, Long> {

    Optional<EventGuidance> findByEvent_Id(Long eventId);
}
