package com.aiinterview.aiinterviewbackend.interview.domain;

/** 문항이 근거로 삼은 {@code interview_knowledge}의 모범 답안 요약. 네이티브 쿼리 결과를 받는 인터페이스 프로젝션이다. */
public interface IdealAnswerSummary {

    Long getQaLogId();

    String getAnswerSummary();
}
