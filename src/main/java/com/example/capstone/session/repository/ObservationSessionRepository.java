package com.example.capstone.session.repository;

import com.example.capstone.session.entity.ObservationSession;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ObservationSessionRepository
        extends JpaRepository<ObservationSession, Long> {
}