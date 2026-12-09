package com.aiinterview.aiinterviewbackend.support;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 테스트에서 AI Worker 대신 {@code report.generated}를 발행한다 (설계 문서 3-3의 2-3 형식). 키는 {@code userId} */
public final class ReportGeneratedMessages {

    public static final String TOPIC = "report.generated";

    private ReportGeneratedMessages() {}

    public static String completed(JsonMapper jsonMapper, String eventId, long userId, long sessionId, long reportId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        payload.put("userId", userId);
        payload.put("reportId", reportId);
        payload.put("totalScore", 87.5);
        payload.put("status", "COMPLETED");
        return envelope(jsonMapper, eventId, payload);
    }

    public static String failed(JsonMapper jsonMapper, String eventId, long userId, long sessionId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        payload.put("userId", userId);
        payload.put("reportId", null);
        payload.put("totalScore", null);
        payload.put("status", "FAILED");
        return envelope(jsonMapper, eventId, payload);
    }

    public static String envelope(JsonMapper jsonMapper, String eventId, Map<String, Object> payload) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId);
        body.put("traceId", "worker-trace");
        body.put("eventType", "REPORT_GENERATED");
        body.put("occurredAt", "2026-12-03T11:40:08+09:00");
        body.put("payload", payload);
        return jsonMapper.writeValueAsString(body);
    }

    /** 공통 헤더를 붙여 동기로 보낸다. 테스트 순서를 보장하려고 결과를 기다린다. */
    public static RecordMetadata send(
            KafkaTemplate<String, String> kafkaTemplate, long userId, String eventId, String value) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, String.valueOf(userId), value);
        record.headers().add("X-Trace-Id", "worker-trace".getBytes(StandardCharsets.UTF_8));
        record.headers().add("X-Event-Id", eventId.getBytes(StandardCharsets.UTF_8));
        record.headers().add("X-Retry-Count", "0".getBytes(StandardCharsets.UTF_8));
        return kafkaTemplate.send(record).get().getRecordMetadata();
    }
}
