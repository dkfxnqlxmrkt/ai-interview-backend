package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaEventPublisher;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;

/**
 * {@code user.withdrawn} 처리 실패의 재시도와 DLQ (설계 문서 3-3의 3장). Boot가 아래 빈을 {@code @KafkaListener} 컨테이너에 적용한다.
 *
 * <ul>
 *   <li>{@code user.withdrawn}: 한 번만 시도한다. 실패하면 {@code user.withdrawn.retry}로 옮긴다
 *   <li>{@code user.withdrawn.retry}: 처음 실패한 때부터 {@link WithdrawalRetryProperties#timeout()}까지 재시도하고, 지나면
 *       {@code user.withdrawn.dlq}로 옮긴다
 *   <li>형식 오류({@link InvalidEventException})는 어느 토픽이든 바로 {@code user.withdrawn.dlq}로 옮긴다
 * </ul>
 *
 * <p>옮기는 발행을 브로커가 확인한 뒤에만 원래 offset을 커밋한다. 발행이 실패하면 예외가 나가 같은 메시지를 다시 읽는다. DLQ 수동 처리는 {@code
 * docs/withdrawal-dlq.md}
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class UserWithdrawnKafkaConfig {

    /** 기본 토픽에서 처음 실패한 시각(ISO-8601). Pod가 재시작돼도 제한 시간을 처음부터 다시 세지 않게 메시지에 싣는다. */
    static final String FIRST_FAILED_AT_HEADER = "X-First-Failed-At";
    /** DLQ로 보낸 이유({@link DlqReason}) */
    static final String DLQ_REASON_HEADER = "X-Dlq-Reason";
    /** DLQ로 보낸 원인 예외의 클래스 이름 */
    static final String DLQ_EXCEPTION_HEADER = "X-Dlq-Exception";

    private static final String DLQ_TOPIC_MDC_KEY = "dlqTopic";
    private static final Duration INITIAL_INTERVAL = Duration.ofSeconds(1);

    enum DlqReason {
        /** 형식 오류 */
        INVALID_FORMAT,
        /** 재시도 제한 시간 초과 */
        RETRY_TIMEOUT
    }

    @Bean
    CommonErrorHandler userWithdrawnErrorHandler(KafkaAckSender sender, WithdrawalRetryProperties properties) {
        DefaultErrorHandler errorHandler =
                new DefaultErrorHandler((record, ex) -> moveOrPause(sender, record, ex), new FixedBackOff(0, 0));
        // 기본 분류는 ClassCastException 등도 재시도하지 않는다. 형식 오류만 재시도에서 뺀다.
        errorHandler.setClassifications(Map.of(InvalidEventException.class, false), true);
        errorHandler.setBackOffFunction(
                (record, ex) -> isRetryTopic(record) ? retryBackOff(firstFailedAt(record), properties) : null);
        // 예외 종류가 바뀌거나 DLQ 발행이 실패해도 간격과 재시도 횟수를 이어서 센다.
        errorHandler.setResetStateOnExceptionChange(false);
        errorHandler.setResetStateOnRecoveryFailure(false);
        errorHandler.setRetryListeners((record, ex, attempt) -> logRetry(record, ex, attempt));
        return errorHandler;
    }

    /** DLQ에 적을 재시도 횟수를 알기 위해 레코드에 전달 횟수 헤더({@code kafka_deliveryAttempt})를 붙인다. */
    @Bean
    ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>> deliveryAttemptHeader() {
        return container -> container.getContainerProperties().setDeliveryAttemptHeader(true);
    }

    static String traceId(ConsumerRecord<?, ?> record) {
        String traceId = header(record, KafkaEventPublisher.TRACE_ID_HEADER);
        return traceId != null ? traceId : TraceIdFilter.newTraceId();
    }

    /** 간격은 두 배씩 늘리되 마지막 시도가 제한 시각에 맞도록 자른다. 이미 지났으면 재시도하지 않는다. */
    private static BackOff retryBackOff(Instant firstFailedAt, WithdrawalRetryProperties properties) {
        Instant deadline = firstFailedAt.plus(properties.timeout());
        ExponentialBackOff intervals = new ExponentialBackOff(INITIAL_INTERVAL.toMillis(), 2);
        intervals.setMaxInterval(properties.maxInterval().toMillis());
        return () -> {
            BackOffExecution next = intervals.start();
            return () -> {
                long remaining = Duration.between(Instant.now(), deadline).toMillis();
                return remaining <= 0 ? BackOffExecution.STOP : Math.min(next.nextBackOff(), remaining);
            };
        };
    }

    /** 옮기지 못하면 컨테이너가 곧바로 같은 메시지를 다시 읽는다. 발행이 바로 실패하는 오류에서 쉬지 않고 도는 것을 막으려고 잠깐 멈춘다. */
    private static void moveOrPause(KafkaAckSender sender, ConsumerRecord<?, ?> record, Exception ex) {
        try {
            moveToNextTopic(sender, record, ex);
        } catch (RuntimeException e) {
            try {
                Thread.sleep(INITIAL_INTERVAL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw e;
        }
    }

    private static void moveToNextTopic(KafkaAckSender sender, ConsumerRecord<?, ?> record, Exception ex) {
        Throwable cause = cause(ex);
        if (cause instanceof InvalidEventException) {
            moveToDlq(sender, record, cause, DlqReason.INVALID_FORMAT);
        } else if (isRetryTopic(record)) {
            moveToDlq(sender, record, cause, DlqReason.RETRY_TIMEOUT);
        } else {
            moveToRetry(sender, record, cause);
        }
    }

    private static void moveToRetry(KafkaAckSender sender, ConsumerRecord<?, ?> record, Throwable cause) {
        send(
                sender,
                record,
                KafkaTopics.USER_WITHDRAWN_RETRY,
                Map.of(FIRST_FAILED_AT_HEADER, Instant.now().toString()));
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, traceId(record))) {
            log.warn(
                    "Withdrawal processing failed, moved to {}. key={}, partition={}, offset={}, cause={}",
                    KafkaTopics.USER_WITHDRAWN_RETRY,
                    record.key(),
                    record.partition(),
                    record.offset(),
                    cause.toString());
        }
    }

    private static void moveToDlq(
            KafkaAckSender sender, ConsumerRecord<?, ?> record, Throwable cause, DlqReason reason) {
        String dlqTopic = KafkaTopics.dlq(KafkaTopics.USER_WITHDRAWN);
        int retryCount = isRetryTopic(record) ? deliveryAttempt(record) : 0;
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
    private static void send(
            KafkaAckSender sender, ConsumerRecord<?, ?> record, String topic, Map<String, String> headers) {
        Headers copied = new RecordHeaders(record.headers().toArray());
        copied.remove(KafkaHeaders.DELIVERY_ATTEMPT);
        headers.forEach((name, value) -> {
            copied.remove(name);
            copied.add(name, value.getBytes(StandardCharsets.UTF_8));
        });
        sender.send(new ProducerRecord<>(
                topic, record.partition(), (String) record.key(), (String) record.value(), copied));
    }

    /** 재시도 토픽에서 실패할 때마다 한 줄만 남긴다. 최대 24시간 반복되므로 스택 트레이스는 DLQ로 보낼 때만 남긴다. */
    private static void logRetry(ConsumerRecord<?, ?> record, Exception ex, int attempt) {
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, traceId(record))) {
            log.warn(
                    "Withdrawal retry failed. key={}, partition={}, offset={}, attempt={}, firstFailedAt={}, cause={}",
                    record.key(),
                    record.partition(),
                    record.offset(),
                    attempt,
                    firstFailedAt(record),
                    cause(ex).toString());
        }
    }

    private static boolean isRetryTopic(ConsumerRecord<?, ?> record) {
        return KafkaTopics.USER_WITHDRAWN_RETRY.equals(record.topic());
    }

    /** 헤더가 없거나 잘못됐으면(재시도 토픽에 직접 넣은 메시지) 토픽에 들어온 시각 */
    private static Instant firstFailedAt(ConsumerRecord<?, ?> record) {
        String value = header(record, FIRST_FAILED_AT_HEADER);
        try {
            return value != null ? Instant.parse(value) : Instant.ofEpochMilli(record.timestamp());
        } catch (DateTimeParseException e) {
            return Instant.ofEpochMilli(record.timestamp());
        }
    }

    /** 리스너가 던진 예외. 컨테이너가 한 겹 감싼다. */
    private static Throwable cause(Exception ex) {
        return ex instanceof ListenerExecutionFailedException && ex.getCause() != null ? ex.getCause() : ex;
    }

    /** 이 Consumer가 재시도 토픽에서 시도한 횟수. Pod가 재시작되면 1부터 다시 센다. */
    private static int deliveryAttempt(ConsumerRecord<?, ?> record) {
        Header attempt = record.headers().lastHeader(KafkaHeaders.DELIVERY_ATTEMPT);
        return attempt == null ? 0 : ByteBuffer.wrap(attempt.value()).getInt();
    }

    private static String header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
