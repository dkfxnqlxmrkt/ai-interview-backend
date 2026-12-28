package com.aiinterview.aiinterviewbackend.notification.application;

import java.math.BigDecimal;

/**
 * Kafka {@code report.generated} 본문의 {@code payload} (설계 문서 3-3의 2-3). AI Worker와 Core API(분석 타임아웃)가 발행한다.
 *
 * @param reportId {@code FAILED}면 {@code null}
 * @param totalScore {@code FAILED}면 {@code null}
 */
public record ReportGeneratedPayload(Long sessionId, Long userId, Long reportId, BigDecimal totalScore, Status status) {

    public enum Status {
        COMPLETED,
        FAILED
    }
}
