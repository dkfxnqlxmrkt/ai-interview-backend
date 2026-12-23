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
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 올바르지 않습니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않거나 만료된 토큰입니다."),
    INVALID_AUTHORIZATION_CODE(HttpStatus.UNAUTHORIZED, "유효하지 않거나 만료된 인증 코드입니다."),
    INVALID_OAUTH2_LINK_TOKEN(HttpStatus.UNAUTHORIZED, "계정 연결 요청이 만료되었거나 유효하지 않습니다. Google 로그인을 다시 시도해 주세요."),
    INVALID_VERIFICATION_CODE(HttpStatus.BAD_REQUEST, "인증 코드가 올바르지 않습니다."),
    VERIFICATION_CODE_EXPIRED(HttpStatus.BAD_REQUEST, "인증 코드가 만료되었거나 요청되지 않았습니다. 인증 코드를 다시 받아 주세요."),
    VERIFICATION_ATTEMPTS_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "인증 코드 입력 횟수를 넘었습니다. 인증 코드를 다시 받아 주세요."),
    EMAIL_VERIFICATION_TOO_FREQUENT(HttpStatus.TOO_MANY_REQUESTS, "인증 코드를 다시 받으려면 잠시 기다려 주세요."),
    EMAIL_NOT_VERIFIED(HttpStatus.BAD_REQUEST, "이메일 인증을 먼저 완료해 주세요."),
    INVALID_CURRENT_PASSWORD(HttpStatus.BAD_REQUEST, "현재 비밀번호가 올바르지 않습니다."),
    EMAIL_MISMATCH(HttpStatus.BAD_REQUEST, "가입한 이메일과 일치하지 않습니다."),
    PASSWORD_NOT_SET(HttpStatus.CONFLICT, "비밀번호가 없는 계정입니다. Google로 로그인해 주세요."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
    DUPLICATE_LOGIN_ID(HttpStatus.CONFLICT, "이미 사용 중인 아이디입니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),
    DUPLICATE_PHONE_NUMBER(HttpStatus.CONFLICT, "이미 사용 중인 전화번호입니다."),
    OAUTH2_EMAIL_NOT_VERIFIED(HttpStatus.CONFLICT, "소셜 계정의 이메일 인증이 확인되지 않아 가입하거나 기존 계정에 연결할 수 없습니다."),
    UNSUPPORTED_OAUTH2_PROVIDER(HttpStatus.BAD_REQUEST, "지원하지 않는 소셜 로그인입니다."),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "로그인에 여러 번 실패하여 계정이 잠겼습니다. 잠시 후 다시 시도하거나 관리자에게 문의해 주세요."),
    SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "면접 세션을 찾을 수 없습니다."),
    INVALID_SESSION_STATUS(HttpStatus.CONFLICT, "현재 세션 상태에서 처리할 수 없는 요청입니다."),
    PREVIOUS_ANSWER_REQUIRED(HttpStatus.CONFLICT, "이전 질문에 답변한 뒤 다음 질문을 요청할 수 있습니다."),
    QUESTION_LIMIT_REACHED(HttpStatus.CONFLICT, "최대 문항 수에 도달했습니다."),
    QA_LOG_NOT_FOUND(HttpStatus.NOT_FOUND, "면접 문항을 찾을 수 없습니다."),
    ANSWER_ALREADY_SUBMITTED(HttpStatus.CONFLICT, "이미 답변한 문항입니다."),
    REPORT_NOT_READY(HttpStatus.CONFLICT, "리포트가 아직 생성되지 않았습니다."),
    AI_WORKER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AI 서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    AI_WORKER_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "AI 서버 응답이 지연되고 있습니다. 잠시 후 다시 시도해 주세요."),
    EMAIL_SEND_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "인증 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String message;
}
