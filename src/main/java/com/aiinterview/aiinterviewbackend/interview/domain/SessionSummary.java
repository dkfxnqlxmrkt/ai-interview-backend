package com.aiinterview.aiinterviewbackend.interview.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 세션 목록 한 행. 세션, 리포트 점수, 문항 수를 쿼리 한 번으로 가져오기 위한 프로젝션이다.
 *
 * @param status DB에 저장된 상태. 응답에는 {@link #statusAt}을 쓴다.
 * @param totalScore 리포트가 없으면 null
 * @param questionCount 출제된 문항 수 ({@code SKIPPED} 포함)
 */
public record SessionSummary(
        Long sessionId,
        Occupation occupation,
        Experience experience,
        SessionStatus status,
        BigDecimal totalScore,
        long questionCount,
        LocalDateTime createdAt,
        LocalDateTime completedAt) {

    /** {@code now} 시점의 상태. 이어하기 제한이 지난 {@code IN_PROGRESS}는 {@code ABANDONED}다. */
    public SessionStatus statusAt(LocalDateTime now, Duration resumeLimit) {
        return status.at(now, createdAt, resumeLimit);
    }
}
