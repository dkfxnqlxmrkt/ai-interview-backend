package com.aiinterview.aiinterviewbackend.global.kafka;

import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Headers;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 도메인 이벤트를 공통 형식({@link EventEnvelope})과 공통 헤더로 감싸 Kafka에 비동기 발행한다 (설계 문서 3-3의 2장, 3장).
 *
 * <p>AFTER_COMMIT 리스너에서 호출하므로 <b>예외를 던지지 않는다</b>. 던지면 DB는 이미 커밋됐는데 API가 500으로 응답한다. 발행 결과를
 * 기다리지 않고({@code send().get()} 금지), 실패는 {@code ERROR} 로그로만 남긴다. 유실된 이벤트는 설계 문서 3-3의 3장 복구 정책으로
 * 처리한다(Outbox 미적용).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KafkaEventPublisher {

    public static final String TRACE_ID_HEADER = "X-Trace-Id";
    public static final String EVENT_ID_HEADER = "X-Event-Id";
    public static final String RETRY_COUNT_HEADER = "X-Retry-Count";

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final String EVENT_ID_MDC_KEY = "eventId";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;

    /**
     * @param key 파티션 키. 같은 키의 메시지는 순서가 보장된다 ({@code sessionId}·{@code userId})
     * @param payload 본문 {@code payload}로 들어갈 객체
     */
    public void publish(String topic, String key, String eventType, Object payload) {
        String eventId = UUID.randomUUID().toString();
        String traceId = currentTraceId();
        try {
            EventEnvelope<Object> envelope = new EventEnvelope<>(
                    eventId, traceId, eventType, OffsetDateTime.now(ZONE).truncatedTo(ChronoUnit.MILLIS), payload);
            ProducerRecord<String, String> record =
                    new ProducerRecord<>(topic, key, jsonMapper.writeValueAsString(envelope));
            addHeaders(record.headers(), traceId, eventId);
            kafkaTemplate.send(record).whenComplete((result, ex) -> {
                if (ex != null) {
                    logFailure(topic, key, eventId, traceId, ex);
                }
            });
        } catch (RuntimeException ex) {
            // 직렬화 실패, 메타데이터 조회 시간 초과(max.block.ms) 등 send()가 바로 던지는 예외
            logFailure(topic, key, eventId, traceId, ex);
        }
    }

    private static void addHeaders(Headers headers, String traceId, String eventId) {
        headers.add(TRACE_ID_HEADER, traceId.getBytes(StandardCharsets.UTF_8));
        headers.add(EVENT_ID_HEADER, eventId.getBytes(StandardCharsets.UTF_8));
        headers.add(RETRY_COUNT_HEADER, "0".getBytes(StandardCharsets.UTF_8));
    }

    private static String currentTraceId() {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return traceId != null ? traceId : TraceIdFilter.newTraceId();
    }

    /**
     * traceId·eventId를 MDC에 넣어 JSON 로그 필드로 남긴다. 콜백은 Producer I/O 스레드에서 실행될 수 있어 MDC가 비어 있다.
     *
     * <p>브로커 장애 시에는 실패한 future가 바로 완료돼 요청 스레드에서 실행되기도 한다. 이때 요청의 MDC를 지우면 이후 로그(접근 로그 등)에서
     * traceId가 빠지므로, 로그를 남긴 뒤 원래 값으로 되돌린다.
     */
    private static void logFailure(String topic, String key, String eventId, String traceId, Throwable ex) {
        String previousTraceId = MDC.get(TraceIdFilter.MDC_KEY);
        String previousEventId = MDC.get(EVENT_ID_MDC_KEY);
        MDC.put(TraceIdFilter.MDC_KEY, traceId);
        MDC.put(EVENT_ID_MDC_KEY, eventId);
        try {
            log.error("Kafka publish failed. topic={}, key={}, eventId={}", topic, key, eventId, ex);
        } finally {
            restore(TraceIdFilter.MDC_KEY, previousTraceId);
            restore(EVENT_ID_MDC_KEY, previousEventId);
        }
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previous);
        }
    }
}
