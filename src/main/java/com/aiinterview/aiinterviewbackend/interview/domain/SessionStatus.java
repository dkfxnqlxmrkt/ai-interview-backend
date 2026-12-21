package com.aiinterview.aiinterviewbackend.interview.domain;

/** 면접 세션 상태. 전이 규칙은 설계 문서 3-3의 4장. */
public enum SessionStatus {
    IN_PROGRESS,
    ANALYZING,
    COMPLETED,
    FAILED,
    /** 내용이 있는 답변 없이 종료됨. 최종 상태이며 리포트를 만들지 않는다. */
    NO_ANSWER
}
