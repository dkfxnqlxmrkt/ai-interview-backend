package com.aiinterview.aiinterviewbackend.notification.application;

import com.aiinterview.aiinterviewbackend.interview.domain.AnalysisTimedOutEvent;
import com.aiinterview.aiinterviewbackend.user.domain.UserWithdrawnEvent;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 커밋이 확정된 알림을 사용자의 SSE 연결로 보낸다 (설계 문서 3-2의 2-3). 연결이 없으면 보내지 않고, 클라이언트는 재연결 후 세션 조회 API로 상태를
 * 확인한다. 받는 사람이 정해진 {@code READY} 알림은 이메일로도 비동기 발송한다.
 */
@Component
@RequiredArgsConstructor
public class NotificationDispatcher {

    public static final String REPORT_READY = "REPORT_READY";
    public static final String REPORT_FAILED = "REPORT_FAILED";

    private final SseEmitterRegistry registry;
    private final EmailNotifier emailNotifier;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void dispatch(ReportNotification notification) {
        switch (notification.type()) {
            case READY -> {
                registry.send(
                        notification.userId(),
                        REPORT_READY,
                        notification.eventId(),
                        new ReportReadyData(
                                notification.sessionId(), notification.reportId(), notification.totalScore()));
                ReportNotification.EmailRecipient recipient = notification.emailRecipient();
                if (recipient != null) {
                    // @Async: 발송·재시도를 기다리지 않는다.
                    emailNotifier.sendReportReady(
                            recipient.email(), recipient.name(), notification.sessionId(), notification.totalScore());
                }
            }
            case FAILED ->
                registry.send(
                        notification.userId(),
                        REPORT_FAILED,
                        notification.eventId(),
                        new ReportFailedData(notification.sessionId()));
        }
    }

    /**
     * 분석 타임아웃으로 {@code FAILED}가 된 세션을 알린다 (설계 문서 3-3의 4-4). Kafka 이벤트가 아니므로 SSE {@code id}는 새로 만든다.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnalysisTimedOut(AnalysisTimedOutEvent event) {
        registry.send(
                event.userId(), REPORT_FAILED, UUID.randomUUID().toString(), new ReportFailedData(event.sessionId()));
    }

    /** 탈퇴한 사용자의 열린 연결을 닫는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserWithdrawn(UserWithdrawnEvent event) {
        registry.disconnect(event.userId());
    }

    /** SSE {@code REPORT_READY} 데이터 */
    public record ReportReadyData(Long sessionId, Long reportId, BigDecimal totalScore) {}

    /** SSE {@code REPORT_FAILED} 데이터 */
    public record ReportFailedData(Long sessionId) {}
}
