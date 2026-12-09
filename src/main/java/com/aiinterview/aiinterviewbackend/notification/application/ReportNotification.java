package com.aiinterview.aiinterviewbackend.notification.application;

import java.math.BigDecimal;

/**
 * 사용자에게 보낼 리포트 알림. 처리 트랜잭션 안에서 발행하고, {@link NotificationDispatcher}가 커밋된 뒤에 SSE로 보낸다.
 *
 * @param eventId SSE 이벤트 {@code id}. Kafka에서 온 알림이면 원본 {@code eventId}
 * @param reportId {@code READY}일 때만 값이 있다
 * @param totalScore {@code READY}일 때만 값이 있다
 */
public record ReportNotification(
        String eventId, Type type, Long userId, Long sessionId, Long reportId, BigDecimal totalScore) {

    public enum Type {
        /** SSE {@code REPORT_READY} */
        READY,
        /** SSE {@code REPORT_FAILED} */
        FAILED
    }

    public static ReportNotification ready(
            String eventId, Long userId, Long sessionId, Long reportId, BigDecimal totalScore) {
        return new ReportNotification(eventId, Type.READY, userId, sessionId, reportId, totalScore);
    }

    public static ReportNotification failed(String eventId, Long userId, Long sessionId) {
        return new ReportNotification(eventId, Type.FAILED, userId, sessionId, null, null);
    }
}
