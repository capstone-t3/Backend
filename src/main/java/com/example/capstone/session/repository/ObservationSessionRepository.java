package com.example.capstone.session.repository;

import com.example.capstone.session.entity.ObservationSession;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ObservationSessionRepository
        extends JpaRepository<ObservationSession, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select s from ObservationSession s where s.id = :id")
    java.util.Optional<ObservationSession> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);
}
