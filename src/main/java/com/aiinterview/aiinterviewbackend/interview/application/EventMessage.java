package com.aiinterview.aiinterviewbackend.interview.application;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 받은 Kafka 메시지. 계약({@code contracts/events/*.schema.json})의 필수 값이 없거나 형식이 다르면 {@link InvalidEventException}을
 * 던진다. 모르는 필드는 무시한다. 본문에 답변·피드백이 있을 수 있으므로 예외 메시지에 받은 값을 넣지 않는다.
 */
record EventMessage(String traceId, JsonNode payload) {

    private static final Pattern UUID_FORMAT = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern TRACE_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern OCCURRED_AT =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?(Z|[+-]\\d{2}:\\d{2})");

    /** 공통 봉투를 확인하고 읽는다. */
    static EventMessage read(JsonMapper jsonMapper, String message, String eventType) {
        JsonNode body = parse(jsonMapper, message);
        requireFormat(body, "eventId", UUID_FORMAT);
        String traceId = requireFormat(body, "traceId", TRACE_ID);
        requireFormat(body, "eventType", Pattern.compile(Pattern.quote(eventType)));
        try {
            OffsetDateTime.parse(requireFormat(body, "occurredAt", OCCURRED_AT));
        } catch (DateTimeParseException e) {
            throw new InvalidEventException("occurredAt이 없는 시각입니다.");
        }
        return new EventMessage(traceId, body.path("payload"));
    }

    long requireId(String field) {
        JsonNode value = payload.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1) {
            throw new InvalidEventException("payload." + field + "가 1 이상의 정수가 아닙니다.");
        }
        return value.asLong();
    }

    UUID requireUuid(String field) {
        return UUID.fromString(requireFormat(payload, field, UUID_FORMAT));
    }

    /** {@code status}가 {@code COMPLETED}면 {@code true}, {@code FAILED}면 {@code false} */
    boolean requireCompleted() {
        return requireFormat(payload, "status", Pattern.compile("COMPLETED|FAILED"))
                .equals("COMPLETED");
    }

    private static JsonNode parse(JsonMapper jsonMapper, String message) {
        if (message == null) {
            throw new InvalidEventException("본문이 없습니다.");
        }
        try {
            return jsonMapper.readTree(message);
        } catch (JacksonException e) {
            throw new InvalidEventException("JSON이 아닙니다.");
        }
    }

    private static String requireFormat(JsonNode node, String field, Pattern format) {
        JsonNode value = node.path(field);
        if (!value.isString() || !format.matcher(value.asString()).matches()) {
            throw new InvalidEventException(field + "가 없거나 형식이 다릅니다.");
        }
        return value.asString();
    }
}
