package com.aiinterview.aiinterviewbackend.global.error;

import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.MDC;

/**
 * API 공통 에러 응답.
 *
 * <pre>
 * {"timestamp": "...", "status": 400, "code": "INVALID_INPUT", "message": "...",
 *  "path": "/api/v1/...", "traceId": "9f8e7d6c5b4a3210", "fieldErrors": [...]}
 * </pre>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        OffsetDateTime timestamp,
        int status,
        String code,
        String message,
        String path,
        String traceId,
        List<FieldError> fieldErrors) {

    /** 서버 기본 시간대와 무관하게 3-2 문서 1-3 형식(+09:00)으로 맞춘다. KafkaEventPublisher와 같다. */
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    /** @param message 사용자에게 보여줄 검증 실패 문구 (설계 문서 3-2의 1-3) */
    public record FieldError(String field, String message) {}

    public static ErrorResponse of(ErrorCode errorCode, String path) {
        return of(errorCode, errorCode.getMessage(), path, null);
    }

    public static ErrorResponse of(ErrorCode errorCode, String message, String path, List<FieldError> fieldErrors) {
        return new ErrorResponse(
                OffsetDateTime.now(ZONE),
                errorCode.getStatus().value(),
                errorCode.name(),
                message,
                path,
                MDC.get(TraceIdFilter.MDC_KEY),
                fieldErrors);
    }
}
