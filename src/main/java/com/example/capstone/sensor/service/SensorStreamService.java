package com.example.capstone.sensor.service;

import java.time.Instant;
import java.util.Map;

import com.example.capstone.sensor.dto.SensorBatchRequest;

import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import tools.jackson.databind.json.JsonMapper;

@Service
public class SensorStreamService {

    private static final String STREAM_KEY = "sensor:stream";

    // redisTemplate: Java 코드에서 Redis에 명령을 보냄, jsonMapper: Java 객체를 JSON 문자열로 변환함
    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;

    public SensorStreamService(
            StringRedisTemplate redisTemplate,
            JsonMapper jsonMapper
    ) {
        this.redisTemplate = redisTemplate;
        this.jsonMapper = jsonMapper;
    }

    public String save(SensorBatchRequest request) {
        // 센서 DTO를 JSON 문자열로 변환
        String payload = jsonMapper.writeValueAsString(request);

        // Redis Stream에 넣을 메시지
        Map<String, String> message = Map.of(
                "payload", payload,
                "enqueuedAt", Instant.now().toString()
        );

        // 메시지 추가
        RecordId recordId = redisTemplate
                .opsForStream()
                .add(STREAM_KEY, message);

        if (recordId == null) {
            throw new IllegalStateException(
                    "Redis Stream 메시지 ID를 받지 못했습니다."
            );
        }

        return recordId.getValue();
    }
}