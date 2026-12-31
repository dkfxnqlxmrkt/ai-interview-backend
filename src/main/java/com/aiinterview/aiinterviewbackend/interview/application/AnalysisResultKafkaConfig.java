package com.aiinterview.aiinterviewbackend.interview.application;

import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.backOffUntil;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.cause;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.deliveryAttempt;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.moveOrPause;
import static com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.traceId;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import com.aiinterview.aiinterviewbackend.interview.application.KafkaRedelivery.DlqReason;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * 채점·리포트 결과 처리 실패의 재시도와 DLQ.
 *
 * <ul>
 *   <li>형식 오류({@link InvalidEventException}): 바로 {@code <원본>.dlq}로 옮긴다
 *   <li>기다리면 풀리는 DB 오류: {@link AnalysisResultRetryProperties#timeout()}까지 재시도한다. AI가 오래 계산한 결과를 DB 재시작 때문에
 *       잃지 않기 위해서다
 *   <li>그 밖의 오류: 1·2·4초 뒤 재시도한다
 * </ul>
 *
 * <p>DLQ 발행을 브로커가 확인한 뒤에만 원래 offset을 커밋한다. 탈퇴 처리의 오류 처리({@link UserWithdrawnKafkaConfig})를 타지 않게 컨테이너
 * 팩토리를 따로 둔다.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class AnalysisResultKafkaConfig {

    static final String CONTAINER_FACTORY = "analysisResultContainerFactory";

    private static final int MAX_RETRIES = 3;

    /** SQLState 앞 두 자리: 접속 끊김, 교착 상태 등으로 롤백, 자원 부족, 종료·취소, 시스템 오류 */
    private static final Set<String> TRANSIENT_SQL_STATES = Set.of("08", "40", "53", "57", "58");

    @Bean(CONTAINER_FACTORY)
    ConcurrentKafkaListenerContainerFactory<Object, Object> analysisResultContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory,
            ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>> customizer,
            KafkaAckSender sender,
            AnalysisResultRetryProperties properties) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory);
        factory.setContainerCustomizer(customizer);
        // 빈으로 만들지 않는다. CommonErrorHandler 빈이 둘이면 Boot가 탈퇴 처리의 것도 적용하지 않는다.
        factory.setCommonErrorHandler(errorHandler(sender, properties));
        return factory;
    }

    private static DefaultErrorHandler errorHandler(KafkaAckSender sender, AnalysisResultRetryProperties properties) {
        ExponentialBackOff retries = new ExponentialBackOff(KafkaRedelivery.INITIAL_INTERVAL.toMillis(), 2);
        retries.setMaxAttempts(MAX_RETRIES);
        DefaultErrorHandler errorHandler =
                new DefaultErrorHandler((record, ex) -> moveOrPause(() -> moveToDlq(sender, record, ex)), retries);
        // 기본 분류는 ClassCastException 등도 재시도하지 않는다. 형식 오류만 재시도에서 뺀다.
        errorHandler.setClassifications(Map.of(InvalidEventException.class, false), true);
        // 예외 종류가 바뀌면 다시 불러 처음부터 센다(기본값). 다른 오류를 재시도하다 DB가 멈춰도 결과를 잃지 않는다.
        errorHandler.setBackOffFunction((record, ex) -> isTransientDbFailure(ex)
                ? backOffUntil(Instant.now().plus(properties.timeout()), properties.maxInterval())
                : null);
        errorHandler.setResetStateOnRecoveryFailure(false);
        errorHandler.setRetryListeners((record, ex, attempt) -> logFailure(record, ex, attempt));
        return errorHandler;
    }

    private static void moveToDlq(KafkaAckSender sender, ConsumerRecord<?, ?> record, Exception ex) {
        Throwable cause = cause(ex);
        KafkaRedelivery.moveToDlq(
                sender,
                record,
                KafkaTopics.dlq(record.topic()),
                cause,
                reason(cause),
                Math.max(deliveryAttempt(record) - 1, 0));
    }

    private static DlqReason reason(Throwable cause) {
        if (cause instanceof InvalidEventException) {
            return DlqReason.INVALID_FORMAT;
        }
        return isTransientDbFailure(cause) ? DlqReason.RETRY_TIMEOUT : DlqReason.RETRY_EXHAUSTED;
    }

    /** 접속하지 못했거나, 커밋 중 끊긴 것처럼 Spring 예외로 구분되지 않는 오류도 있어 원인을 끝까지 본다. */
    static boolean isTransientDbFailure(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotCreateTransactionException || cause instanceof TransactionTimedOutException) {
                return true;
            }
            // 트랜잭션 중에 접속이 끊기면 롤백도 실패해, 처음 오류 대신 SQLState가 없는 Hikari의 "Connection is closed"만 남는다.
            if (cause instanceof SQLException sql
                    && (sql.getSQLState() == null
                            || TRANSIENT_SQL_STATES.stream()
                                    .anyMatch(state -> sql.getSQLState().startsWith(state)))) {
                return true;
            }
        }
        return false;
    }

    private static void logFailure(ConsumerRecord<?, ?> record, Exception ex, int attempt) {
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, traceId(record))) {
            log.warn(
                    "Analysis result processing failed. topic={}, key={}, partition={}, offset={}, attempt={}, cause={}",
                    record.topic(),
                    record.key(),
                    record.partition(),
                    record.offset(),
                    attempt,
                    cause(ex).toString());
        }
    }
}
