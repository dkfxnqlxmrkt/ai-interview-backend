package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.EventEnvelope;
import java.math.BigDecimal;

/**
 * {@code report.generated}의 payload. 받는 쪽(알림 서비스)이 화면 알림과 이메일을 보낸다. {@code FAILED}여도 {@code reportId}·{@code
 * totalScore} 키를 빼지 않고 {@code null}로 보낸다 (설계 문서 3-3의 2-3).
 */
record ReportGeneratedPayload(long sessionId, long userId, Long reportId, BigDecimal totalScore, String status) {

    static EventEnvelope<ReportGeneratedPayload> completed(
            long sessionId, long userId, long reportId, BigDecimal totalScore) {
        return envelope(new ReportGeneratedPayload(sessionId, userId, reportId, totalScore, "COMPLETED"));
    }

    static EventEnvelope<ReportGeneratedPayload> failed(long sessionId, long userId) {
        return envelope(new ReportGeneratedPayload(sessionId, userId, null, null, "FAILED"));
    }

    private static EventEnvelope<ReportGeneratedPayload> envelope(ReportGeneratedPayload payload) {
        return EventEnvelope.now("REPORT_GENERATED", payload);
    }
}
