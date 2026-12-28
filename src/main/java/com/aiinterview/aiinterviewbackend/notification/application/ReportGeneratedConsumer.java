package com.aiinterview.aiinterviewbackend.notification.application;

import com.aiinterview.aiinterviewbackend.global.kafka.EventEnvelope;
import com.aiinterview.aiinterviewbackend.global.kafka.InvalidEventException;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI Worker와 Core API(분석 타임아웃)가 발행한 {@code report.generated}를 소비한다 (Consumer Group {@code notification-sender}, 설계 문서 3-3의 1장·5장).
 *
 * <p>형식이 계약과 다르면 재시도 없이 DLQ로 보내고(JSON 파싱 실패, {@link InvalidEventException}), 그 밖의 처리 실패는 재시도 후 DLQ로
 * 보낸다 ({@code KafkaConsumerConfig}). 헤더 {@code X-Trace-Id}는 공통 인터셉터가 MDC에 바인딩한다.
 */
@Component
@RequiredArgsConstructor
public class ReportGeneratedConsumer {

    static final String EVENT_TYPE = "REPORT_GENERATED";
    private static final TypeReference<EventEnvelope<ReportGeneratedPayload>> ENVELOPE_TYPE = new TypeReference<>() {};

    private final JsonMapper jsonMapper;
    private final NotificationService notificationService;

    @KafkaListener(topics = KafkaTopics.REPORT_GENERATED, groupId = "${app.notification.consumer-group}")
    public void consume(String message) {
        EventEnvelope<ReportGeneratedPayload> envelope = jsonMapper.readValue(message, ENVELOPE_TYPE);
        notificationService.handleReportGenerated(eventId(envelope), validate(envelope));
    }

    private static UUID eventId(EventEnvelope<?> envelope) {
        try {
            return UUID.fromString(envelope.eventId());
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new InvalidEventException("eventId가 UUID가 아닙니다: " + envelope.eventId());
        }
    }

    private static ReportGeneratedPayload validate(EventEnvelope<ReportGeneratedPayload> envelope) {
        if (!EVENT_TYPE.equals(envelope.eventType())) {
            throw new InvalidEventException("eventType이 " + EVENT_TYPE + "가 아닙니다: " + envelope.eventType());
        }
        ReportGeneratedPayload payload = envelope.payload();
        if (payload == null || payload.sessionId() == null || payload.userId() == null || payload.status() == null) {
            throw new InvalidEventException("payload의 sessionId·userId·status는 필수입니다.");
        }
        if (payload.status() == ReportGeneratedPayload.Status.COMPLETED && payload.reportId() == null) {
            throw new InvalidEventException("COMPLETED이면 reportId가 필요합니다. sessionId=" + payload.sessionId());
        }
        return payload;
    }
}
