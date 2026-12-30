package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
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

    // 계약(contracts/events/user.withdrawn.schema.json)과 같은 형식
    private static final Pattern EVENT_ID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern TRACE_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern EVENT_TYPE = Pattern.compile("USER_WITHDRAWN");
    private static final Pattern OCCURRED_AT =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?(Z|[+-]\\d{2}:\\d{2})");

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
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, UserWithdrawnKafkaConfig.traceId(record))) {
            withdrawnUserService.deleteInterviews(withdrawnUserId(record.value()));
        }
    }

    /** @throws InvalidEventException 계약의 필수 값이 없거나 형식이 다르다. 모르는 필드는 무시한다. */
    long withdrawnUserId(String message) {
        JsonNode body = read(message);
        requireText(body, "eventId", EVENT_ID);
        requireText(body, "traceId", TRACE_ID);
        requireText(body, "eventType", EVENT_TYPE);
        requireDateTime(requireText(body, "occurredAt", OCCURRED_AT));
        JsonNode userId = body.path("payload").path("userId");
        if (!userId.isIntegralNumber() || !userId.canConvertToLong() || userId.asLong() < 1) {
            throw new InvalidEventException("payload.userId가 1 이상의 정수가 아닙니다.");
        }
        return userId.asLong();
    }

    private JsonNode read(String message) {
        if (message == null) {
            throw new InvalidEventException("본문이 없습니다.");
        }
        try {
            return jsonMapper.readTree(message);
        } catch (JacksonException e) {
            throw new InvalidEventException("JSON이 아닙니다: " + e.getOriginalMessage());
        }
    }

    private static String requireText(JsonNode body, String field, Pattern format) {
        JsonNode value = body.path(field);
        if (!value.isString() || !format.matcher(value.asString()).matches()) {
            throw new InvalidEventException(field + "가 없거나 형식이 다릅니다.");
        }
        return value.asString();
    }

    private static void requireDateTime(String value) {
        try {
            OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            throw new InvalidEventException("occurredAt이 없는 시각입니다: " + value);
        }
    }
}
