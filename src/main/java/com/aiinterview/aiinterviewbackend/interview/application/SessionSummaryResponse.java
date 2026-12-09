package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionSummary;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 세션 목록 항목 (설계 문서 3-2의 2-2).
 *
 * @param totalScore 리포트가 없으면 null
 * @param questionCount 출제된 문항 수. 미답변으로 종료된 {@code SKIPPED} 문항도 센다.
 */
public record SessionSummaryResponse(
        Long sessionId,
        Occupation occupation,
        Experience experience,
        SessionStatus status,
        BigDecimal totalScore,
        long questionCount,
        LocalDateTime createdAt,
        LocalDateTime completedAt) {

    static SessionSummaryResponse from(SessionSummary summary) {
        return new SessionSummaryResponse(
                summary.sessionId(),
                summary.occupation(),
                summary.experience(),
                summary.status(),
                summary.totalScore(),
                summary.questionCount(),
                summary.createdAt(),
                summary.completedAt());
    }
}
