package com.aiinterview.aiinterviewbackend.global.kafka;

import java.time.OffsetDateTime;

/**
 * Kafka 메시지 본문의 공통 형식 (설계 문서 3-3의 2장).
 *
 * <p>{@code eventId}·{@code traceId}는 헤더({@code X-Event-Id}·{@code X-Trace-Id})와 같은 값이다. Consumer의 멱등성 판단 등
 * 비즈니스 로직은 본문 값을 쓴다.
 *
 * @param eventId 발행할 때마다 새로 만드는 UUID. 같은 도메인 이벤트를 재발행해도 다르다.
 * @param eventType {@code ANSWER_SUBMITTED}처럼 토픽에 대응하는 대문자 이름
 * @param occurredAt 오프셋을 포함한 ISO-8601 시각 ({@code +09:00})
 * @param payload 토픽별 본문. 도메인 이벤트 record를 그대로 넣는다.
 */
public record EventEnvelope<T>(
        String eventId, String traceId, String eventType, OffsetDateTime occurredAt, T payload) {}
