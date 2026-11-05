package com.example.capstone.event.service;

import com.example.capstone.child.repository.ChildRepository;
import com.example.capstone.event.dto.response.EventListResponse;
import com.example.capstone.event.repository.ObservationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ChildEventService {

    private final ChildRepository childRepository;
    private final ObservationEventRepository observationEventRepository;

    @Transactional(readOnly = true)
    public List<EventListResponse> getEvents(Long childId) {
        if (!childRepository.existsById(childId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "해당 아동이 존재하지 않습니다.");
        }

        // TODO: 인증 및 아동-보호자 관계 도입 후 해당 아동에 대한 조회 권한을 검증한다.
        return observationEventRepository.findBySession_Child_IdOrderByDetectedAtDescIdDesc(childId)
                .stream().map(EventListResponse::from).toList();
    }
}
