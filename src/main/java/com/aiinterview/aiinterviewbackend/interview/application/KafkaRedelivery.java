package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaEventPublisher;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.MDC;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.util.backoff.ExponentialBackOff;

/** 처리에 실패한 메시지의 재시도 간격과 DLQ 이동. {@link UserWithdrawnKafkaConfig}와 {@link AnalysisResultKafkaConfig}가 함께 쓴다. */
@Slf4j
final class KafkaRedelivery {

    /** DLQ로 보낸 이유({@link DlqReason}) */
    static final String DLQ_REASON_HEADER = "X-Dlq-Reason";
    /** DLQ로 보낸 원인 예외의 클래스 이름 */
    static final String DLQ_EXCEPTION_HEADER = "X-Dlq-Exception";

    static final Duration INITIAL_INTERVAL = Duration.ofSeconds(1);

    private static final String DLQ_TOPIC_MDC_KEY = "dlqTopic";

    enum DlqReason {
        /** 형식 오류 */
        INVALID_FORMAT,
        /** 재시도 제한 시간 초과 */
        RETRY_TIMEOUT,
        /** 재시도 횟수 초과 */
        RETRY_EXHAUSTED
    }

    private KafkaRedelivery() {}

    /** 간격은 1초부터 두 배씩 늘리되 마지막 시도가 제한 시각에 맞도록 자른다. 이미 지났으면 재시도하지 않는다. */
    static BackOff backOffUntil(Instant deadline, Duration maxInterval) {
        ExponentialBackOff intervals = new ExponentialBackOff(INITIAL_INTERVAL.toMillis(), 2);
        intervals.setMaxInterval(maxInterval.toMillis());
        return () -> {
            BackOffExecution next = intervals.start();
            return () -> {
                long remaining = Duration.between(Instant.now(), deadline).toMillis();
                return remaining <= 0 ? BackOffExecution.STOP : Math.min(next.nextBackOff(), remaining);
            };
        };
    }

    /** 옮기지 못하면 컨테이너가 곧바로 같은 메시지를 다시 읽는다. 발행이 바로 실패하는 오류에서 쉬지 않고 도는 것을 막으려고 잠깐 멈춘다. */
    static void moveOrPause(Runnable move) {
        try {
            move.run();
        } catch (RuntimeException e) {
            try {
                Thread.sleep(INITIAL_INTERVAL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw e;
        }
    }

    static void moveToDlq(
            KafkaAckSender sender,
            ConsumerRecord<?, ?> record,
            String dlqTopic,
            Throwable cause,
            DlqReason reason,
            int retryCount) {
        send(
                sender,
                record,
                dlqTopic,
                Map.of(
                        KafkaEventPublisher.RETRY_COUNT_HEADER,
                        String.valueOf(retryCount),
                        DLQ_REASON_HEADER,
                        reason.name(),
                        DLQ_EXCEPTION_HEADER,
                        cause.getClass().getName()));
        try (var trace = MDC.putCloseable(TraceIdFilter.MDC_KEY, traceId(record));
                var dlq = MDC.putCloseable(DLQ_TOPIC_MDC_KEY, dlqTopic)) {
            log.error(
                    "Kafka message moved to DLQ. topic={}, partition={}, offset={}, key={}, eventId={}, retryCount={},"
                            + " reason={}",
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    record.key(),
                    header(record, KafkaEventPublisher.EVENT_ID_HEADER),
                    retryCount,
                    reason,
                    cause);
        }
    }

    /** 키·본문·헤더를 그대로 두고 {@code headers}만 바꿔 같은 파티션에 넣는다. 확인받지 못하면 예외를 던진다. */
    static void send(KafkaAckSender sender, ConsumerRecord<?, ?> record, String topic, Map<String, String> headers) {
        Headers copied = new RecordHeaders(record.headers().toArray());
        copied.remove(KafkaHeaders.DELIVERY_ATTEMPT);
        headers.forEach((name, value) -> {
            copied.remove(name);
            copied.add(name, value.getBytes(StandardCharsets.UTF_8));
        });
        sender.send(new ProducerRecord<>(
                topic, record.partition(), (String) record.key(), (String) record.value(), copied));
    }

    static String traceId(ConsumerRecord<?, ?> record) {
        String traceId = header(record, KafkaEventPublisher.TRACE_ID_HEADER);
        return traceId != null ? traceId : TraceIdFilter.newTraceId();
    }

    static String header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    /** 리스너가 던진 예외. 컨테이너가 한 겹 감싼다. */
    static Throwable cause(Exception ex) {
        return ex instanceof ListenerExecutionFailedException && ex.getCause() != null ? ex.getCause() : ex;
    }

    /** 이 Consumer가 이 토픽에서 시도한 횟수. Pod가 재시작되면 1부터 다시 센다. */
    static int deliveryAttempt(ConsumerRecord<?, ?> record) {
        Header attempt = record.headers().lastHeader(KafkaHeaders.DELIVERY_ATTEMPT);
        return attempt == null ? 0 : ByteBuffer.wrap(attempt.value()).getInt();
    }
}
