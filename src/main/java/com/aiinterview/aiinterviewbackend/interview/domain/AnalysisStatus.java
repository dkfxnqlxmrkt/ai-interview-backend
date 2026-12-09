package com.aiinterview.aiinterviewbackend.interview.domain;

/** 문항별 답변 분석 상태. {@code SKIPPED}는 면접 종료 시 미답변 문항. */
public enum AnalysisStatus {
    PENDING,
    ANALYZING,
    COMPLETED,
    FAILED,
    SKIPPED
}
