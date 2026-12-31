package com.aiinterview.aiinterviewbackend.global.kafka;

import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 빠지면 안 되는 이벤트의 아웃박스({@code event_outbox}, 설계 문서 3-3의 7-3). DB 변경과 함께 저장한 뒤 브로커가 확인할 때까지 보낸다.
 *
 * <p>본문을 통째로 저장하므로 다시 보내도 {@code eventId}와 내용이 같다. 본문에 답변 원문이 있을 수 있으니 로그에 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EventOutbox {

    /** Kafka가 오래 멈춰 많이 밀려도 한 번에 메모리로 읽는 양을 제한한다. 나머지는 다음 주기에 보낸다. */
    private static final int BATCH_SIZE = 100;

    /** 시도할 때마다 AdminClient를 새로 만들므로 발행 주기(1초)마다 하지 않는다. */
    private static final Duration DECLARE_RETRY_INTERVAL = Duration.ofSeconds(10);

    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper jsonMapper;
    private final KafkaAckSender sender;
    private final KafkaAdmin kafkaAdmin;

    private boolean topicsDeclared;
    private long lastDeclareFailure;

    private record Pending(long idx, String topic, String messageKey, String eventId, String traceId, String message) {}

    /** DB를 바꾸는 트랜잭션 안에서 부른다. 롤백되면 이벤트도 남지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void save(String topic, String key, EventEnvelope<?> envelope) {
        jdbcTemplate.update(
                "INSERT INTO event_outbox (topic, message_key, event_id, trace_id, message) VALUES (?, ?, ?, ?, ?)",
                topic,
                key,
                UUID.fromString(envelope.eventId()),
                envelope.traceId(),
                jsonMapper.writeValueAsString(envelope));
    }

    /** 아직 보내지 않은 이벤트를 지운다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(List<String> topics, List<String> keys) {
        jdbcTemplate.update(
                "DELETE FROM event_outbox WHERE topic = ANY (?) AND message_key = ANY (?)",
                topics.toArray(String[]::new),
                keys.toArray(String[]::new));
    }

    /**
     * 저장된 이벤트를 순서대로 보내고, 브로커가 확인한 것만 지운다. 하나라도 실패하면 멈추고 다음 주기에 이어서 보낸다. 같은 면접의 순서를 지키고, 브로커가
     * 멈췄을 때 행마다 기다리지 않기 위해서다.
     *
     * <p>Pod가 잠깐 둘이면 같은 이벤트가 두 번 나갈 수 있다. 받는 쪽은 중복을 견딘다.
     */
    public void publishPending() {
        List<Pending> pending = jdbcTemplate.query(
                "SELECT idx, topic, message_key, event_id, trace_id, message FROM event_outbox ORDER BY idx LIMIT ?",
                new DataClassRowMapper<>(Pending.class),
                BATCH_SIZE);
        if (pending.isEmpty() || (!topicsDeclared && !declareTopics())) {
            return;
        }
        for (Pending event : pending) {
            try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, event.traceId())) {
                if (!publish(event)) {
                    return;
                }
            }
        }
    }

    /** 기동할 때 브로커가 없으면 토픽 선언이 실패하고 다시 하지 않는다. 없는 토픽에는 보낼 수 없으므로 성공할 때까지 여기서 다시 선언한다. */
    private boolean declareTopics() {
        if (lastDeclareFailure != 0 && System.nanoTime() - lastDeclareFailure < DECLARE_RETRY_INTERVAL.toNanos()) {
            return false;
        }
        String cause = "not initialized";
        try {
            topicsDeclared = kafkaAdmin.initialize();
        } catch (RuntimeException e) {
            cause = String.valueOf(e.getCause());
        }
        if (!topicsDeclared) {
            lastDeclareFailure = System.nanoTime();
            log.warn("Topic declaration failed, will retry. cause={}", cause);
        }
        return topicsDeclared;
    }

    private boolean publish(Pending event) {
        try {
            sender.send(KafkaEventPublisher.record(
                    event.topic(), event.messageKey(), event.message(), event.traceId(), event.eventId()));
        } catch (RuntimeException e) {
            log.warn(
                    "Outbox publish failed, will retry. topic={}, key={}, eventId={}, cause={}",
                    event.topic(),
                    event.messageKey(),
                    event.eventId(),
                    e.toString());
            return false;
        }
        jdbcTemplate.update("DELETE FROM event_outbox WHERE idx = ?", event.idx());
        return true;
    }
}
