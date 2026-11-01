package com.example.capstone.event.repository;

import com.example.capstone.event.entity.ObservationEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ObservationEventRepository extends JpaRepository<ObservationEvent, Long> {

    List<ObservationEvent> findBySession_IdOrderByDetectedAtDescIdDesc(Long sessionId);
}
