package com.aiinterview.aiinterviewbackend.global.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** API 공통 에러 코드. 응답 본문의 {@code code} 필드로 노출된다. */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않거나 만료된 토큰입니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
    SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "면접 세션을 찾을 수 없습니다."),
    INVALID_SESSION_STATUS(HttpStatus.CONFLICT, "현재 세션 상태에서 처리할 수 없는 요청입니다."),
    PREVIOUS_ANSWER_REQUIRED(HttpStatus.CONFLICT, "이전 질문에 답변한 뒤 다음 질문을 요청할 수 있습니다."),
    QUESTION_LIMIT_REACHED(HttpStatus.CONFLICT, "최대 문항 수에 도달했습니다."),
    QA_LOG_NOT_FOUND(HttpStatus.NOT_FOUND, "면접 문항을 찾을 수 없습니다."),
    ANSWER_ALREADY_SUBMITTED(HttpStatus.CONFLICT, "이미 답변한 문항입니다."),
    REPORT_NOT_READY(HttpStatus.CONFLICT, "리포트가 아직 생성되지 않았습니다."),
    AI_WORKER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AI 서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    AI_WORKER_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "AI 서버 응답이 지연되고 있습니다. 잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String message;
}
