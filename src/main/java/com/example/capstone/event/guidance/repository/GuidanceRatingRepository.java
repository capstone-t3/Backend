package com.example.capstone.event.guidance.repository;

import com.example.capstone.event.guidance.entity.GuidanceRating;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GuidanceRatingRepository extends JpaRepository<GuidanceRating, Long> {
    Optional<GuidanceRating> findByEvent_IdAndCandidateId(Long eventId, Long candidateId);
    List<GuidanceRating> findTop12ByEvent_Session_Child_IdAndEvent_IdNotOrderByIdDesc(Long childId, Long eventId);
}
