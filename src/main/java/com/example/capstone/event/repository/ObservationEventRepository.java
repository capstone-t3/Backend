package com.example.capstone.event.repository;

import com.example.capstone.event.entity.ObservationEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface ObservationEventRepository extends JpaRepository<ObservationEvent, Long> {

    List<ObservationEvent> findBySession_IdOrderByDetectedAtDescIdDesc(Long sessionId);

    List<ObservationEvent> findBySession_Child_IdOrderByDetectedAtDescIdDesc(Long childId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from ObservationEvent e where e.id = :eventId")
    Optional<ObservationEvent> findByIdForUpdate(@Param("eventId") Long eventId);
}
