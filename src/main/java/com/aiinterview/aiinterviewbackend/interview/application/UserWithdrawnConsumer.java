package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탈퇴 소식을 받아 그 회원의 면접 기록을 지운다 (설계 문서 2-1의 5-5). 실패 처리는 {@link UserWithdrawnKafkaConfig}에 있다.
 *
 * <p>재시도 대기가 기본 토픽을 막지 않도록 컨테이너와 Consumer Group을 나눈다. 같은 소식을 두 번 받아도 결과가 같아 {@code processed_events}는
 * 쓰지 않는다.
 */
@Component
@RequiredArgsConstructor
class UserWithdrawnConsumer {

    static final String GROUP = "interview-withdrawal";
    static final String RETRY_GROUP = "interview-withdrawal-retry";

    private final WithdrawnUserService withdrawnUserService;
    private final JsonMapper jsonMapper;

    @KafkaListener(id = GROUP, topics = KafkaTopics.USER_WITHDRAWN)
    void consume(ConsumerRecord<String, String> record) {
        handle(record);
    }

    /** 파티션마다 스레드를 둔다. 한 파티션이 재시도를 기다리는 동안 다른 파티션은 계속 처리한다. */
    @KafkaListener(
            id = RETRY_GROUP,
            topics = KafkaTopics.USER_WITHDRAWN_RETRY,
            concurrency = "${app.kafka.topic.partitions}")
    void retry(ConsumerRecord<String, String> record) {
        handle(record);
    }

    private void handle(ConsumerRecord<String, String> record) {
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, KafkaRedelivery.traceId(record))) {
            withdrawnUserService.deleteInterviews(withdrawnUserId(record.value()));
        }
    }

    /** @throws InvalidEventException 계약의 필수 값이 없거나 형식이 다르다. 모르는 필드는 무시한다. */
    long withdrawnUserId(String message) {
        return EventMessage.read(jsonMapper, message, "USER_WITHDRAWN").requireId("userId");
    }
}
