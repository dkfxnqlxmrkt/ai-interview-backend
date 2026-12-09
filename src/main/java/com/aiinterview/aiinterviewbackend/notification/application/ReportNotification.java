package com.aiinterview.aiinterviewbackend.notification.application;

import java.math.BigDecimal;

/**
 * 사용자에게 보낼 리포트 알림. 처리 트랜잭션 안에서 발행하고, {@link NotificationDispatcher}가 커밋된 뒤에 SSE로 보낸다.
 *
 * @param eventId SSE 이벤트 {@code id}. Kafka에서 온 알림이면 원본 {@code eventId}
 * @param reportId {@code READY}일 때만 값이 있다
 * @param totalScore {@code READY}일 때만 값이 있다
 * @param emailRecipient 이메일로도 알릴 때만 값이 있다 ({@code READY}이고 이메일 알림이 켜져 있을 때)
 */
public record ReportNotification(
        String eventId,
        Type type,
        Long userId,
        Long sessionId,
        Long reportId,
        BigDecimal totalScore,
        EmailRecipient emailRecipient) {

    /** 개인정보는 Kafka 이벤트에 넣지 않으므로(설계 문서 3-3의 2장) 처리 트랜잭션에서 DB로 조회해 채운다. */
    public record EmailRecipient(String email, String name) {

        /** 이벤트가 로그에 찍혀도 개인정보가 남지 않도록 가린다. */
        @Override
        public String toString() {
            return "EmailRecipient[***]";
        }
    }

    public enum Type {
        /** SSE {@code REPORT_READY} */
        READY,
        /** SSE {@code REPORT_FAILED} */
        FAILED
    }

    public static ReportNotification ready(
            String eventId,
            Long userId,
            Long sessionId,
            Long reportId,
            BigDecimal totalScore,
            EmailRecipient emailRecipient) {
        return new ReportNotification(eventId, Type.READY, userId, sessionId, reportId, totalScore, emailRecipient);
    }

    public static ReportNotification failed(String eventId, Long userId, Long sessionId) {
        return new ReportNotification(eventId, Type.FAILED, userId, sessionId, null, null, null);
    }
}
