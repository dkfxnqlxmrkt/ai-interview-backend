package com.aiinterview.aiinterviewbackend.interview.domain;

import java.time.Duration;
import java.time.LocalDateTime;

/** 면접 세션 상태. 전이 규칙은 설계 문서 3-3의 4장. */
public enum SessionStatus {
    IN_PROGRESS,
    ANALYZING,
    COMPLETED,
    FAILED,
    /** 내용이 있는 답변 없이 종료됨. 최종 상태이며 리포트를 만들지 않는다. */
    NO_ANSWER,
    /** 중단됨. DB에 저장하지 않고 {@link #at}으로 계산하는 응답 전용 값이다. DB에는 {@code IN_PROGRESS}로 남는다. */
    ABANDONED;

    /**
     * 저장된 상태를 {@code now} 시점의 상태로 바꾼다. {@code IN_PROGRESS}로 {@code createdAt}부터 {@code resumeLimit}에 도달했으면 {@code
     * ABANDONED}, 그 외에는 그대로다 (설계 문서 3-2의 2-1).
     */
    SessionStatus at(LocalDateTime now, LocalDateTime createdAt, Duration resumeLimit) {
        boolean resumable = createdAt.plus(resumeLimit).isAfter(now);
        return this == IN_PROGRESS && !resumable ? ABANDONED : this;
    }
}
