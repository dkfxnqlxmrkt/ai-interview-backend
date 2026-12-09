package com.aiinterview.aiinterviewbackend.interview.domain;

public enum QuestionType {
    /** 본질문 */
    MAIN,
    /** 꼬리질문. 연속 1회까지 (AI Worker가 지킨다) */
    FOLLOW_UP
}
