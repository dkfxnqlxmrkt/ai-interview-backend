package com.aiinterview.aiinterviewbackend.interview.domain;

/** 면접 세션 상태. 전이 규칙은 설계 문서 3-3의 4장. */
public enum SessionStatus {
    IN_PROGRESS,
    ANALYZING,
    COMPLETED,
    FAILED
}
