package com.aiinterview.aiinterviewbackend.global.error;

import lombok.Getter;

/** 다시 시도할 수 있을 때까지 남은 초를 응답 헤더 {@code Retry-After}로 알려 주는 {@link BusinessException}. */
@Getter
public class RetryAfterException extends BusinessException {

    private final long retryAfterSeconds;

    public RetryAfterException(ErrorCode errorCode, long retryAfterSeconds) {
        super(errorCode);
        this.retryAfterSeconds = retryAfterSeconds;
    }
}
