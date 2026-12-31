package com.aiinterview.aiinterviewbackend.interview.application;

import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.backOffUntil;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.cause;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.deliveryAttempt;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.header;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.moveOrPause;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.send;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.traceId;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.DlqReason;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * {@code user.withdrawn} 처리 실패의 재시도와 DLQ (설계 문서 3-3의 3장). Boot가 아래 빈을 기본 리스너 컨테이너 팩토리에 적용한다. {@link
 * CommonErrorHandler} 빈이 둘이면 Boot가 어느 것도 적용하지 않으므로 이 하나만 둔다.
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

    @Bean
    CommonErrorHandler userWithdrawnErrorHandler(KafkaAckSender sender, WithdrawalRetryProperties properties) {
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(
                (record, ex) -> moveOrPause(() -> moveToNextTopic(sender, record, ex)), new FixedBackOff(0, 0));
        // 기본 분류는 ClassCastException 등도 재시도하지 않는다. 형식 오류만 재시도에서 뺀다.
        errorHandler.setClassifications(Map.of(InvalidEventException.class, false), true);
        errorHandler.setBackOffFunction((record, ex) -> isRetryTopic(record)
                ? backOffUntil(firstFailedAt(record).plus(properties.timeout()), properties.maxInterval())
                : null);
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
        KafkaRedelivery.moveToDlq(
                sender,
                record,
                KafkaTopics.dlq(KafkaTopics.USER_WITHDRAWN),
                cause,
                reason,
                isRetryTopic(record) ? deliveryAttempt(record) : 0);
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
}
