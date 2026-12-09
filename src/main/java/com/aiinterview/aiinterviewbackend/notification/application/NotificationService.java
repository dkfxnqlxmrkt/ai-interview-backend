package com.aiinterview.aiinterviewbackend.notification.application;

import com.aiinterview.aiinterviewbackend.global.kafka.ProcessedEvents;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code report.generated} 처리 (설계 문서 3-3의 5장).
 *
 * <p>{@code processed_events} 기록과 알림 이벤트 발행을 한 트랜잭션에서 한다. 같은 {@code eventId}를 다시 받으면 기록이 반영되지 않으므로
 * 건너뛴다. SSE 같은 DB 밖 부수 효과는 커밋된 뒤에 {@link NotificationDispatcher}가 실행한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final ProcessedEvents processedEvents;
    private final ApplicationEventPublisher eventPublisher;
    private final NotificationProperties properties;

    /** @return 처리했으면 {@code true}, 이미 처리한 이벤트라 건너뛰었으면 {@code false} */
    @Transactional
    public boolean handleReportGenerated(UUID eventId, ReportGeneratedPayload payload) {
        if (!processedEvents.markProcessed(eventId, properties.consumerGroup())) {
            log.info("Duplicate report.generated skipped. eventId={}, sessionId={}", eventId, payload.sessionId());
            return false;
        }
        eventPublisher.publishEvent(
                switch (payload.status()) {
                    case COMPLETED ->
                        ReportNotification.ready(
                                eventId.toString(),
                                payload.userId(),
                                payload.sessionId(),
                                payload.reportId(),
                                payload.totalScore());
                    case FAILED -> ReportNotification.failed(eventId.toString(), payload.userId(), payload.sessionId());
                });
        return true;
    }
}
