package com.example.capstone.event.feedback.repository;

import com.example.capstone.event.feedback.entity.EventFeedback;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EventFeedbackRepository extends JpaRepository<EventFeedback, Long> {
    boolean existsByEvent_Id(Long eventId);

    Optional<EventFeedback> findFirstByEvent_IdOrderByIdDesc(Long eventId);
}
