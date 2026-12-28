package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaEventPublisher;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.interview.domain.AnalysisTimedOutEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.AnswerSubmittedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewCompletedEvent;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 면접 도메인 이벤트를 DB 커밋이 확정된 뒤에만 Kafka로 발행한다 (설계 문서 3-3의 3장). 롤백되면 발행하지 않는다.
 *
 * <p>요청 스레드에서 동기로 실행되므로 MDC의 {@code traceId}가 그대로 메시지에 실린다. 파티션 키는 {@code sessionId}({@code
 * report.generated}만 {@code userId})로, 같은 키의 메시지는 순서가 보장된다 (설계 문서 3-3의 1장).
 */
@Component
@RequiredArgsConstructor
public class InterviewEventKafkaListener {

    static final String ANSWER_SUBMITTED = "ANSWER_SUBMITTED";
    static final String INTERVIEW_COMPLETED = "INTERVIEW_COMPLETED";
    static final String REPORT_GENERATED = "REPORT_GENERATED";

    private final KafkaEventPublisher publisher;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnswerSubmitted(AnswerSubmittedEvent event) {
        publisher.publish(KafkaTopics.ANSWER_SUBMITTED, String.valueOf(event.sessionId()), ANSWER_SUBMITTED, event);
    }

    /** {@code finish} 재호출로 재발행할 때도 {@code eventId}는 발행기가 새로 만든다 (설계 문서 3-3의 4-3). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onInterviewCompleted(InterviewCompletedEvent event) {
        publisher.publish(
                KafkaTopics.INTERVIEW_COMPLETED, String.valueOf(event.sessionId()), INTERVIEW_COMPLETED, event);
    }

    /** 분석 타임아웃을 AI Worker의 실패 알림과 같은 메시지로 발행한다 (설계 문서 3-3의 4-4). SSE는 Consumer가 보낸다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnalysisTimedOut(AnalysisTimedOutEvent event) {
        publisher.publish(
                KafkaTopics.REPORT_GENERATED,
                String.valueOf(event.userId()),
                REPORT_GENERATED,
                new ReportFailedPayload(event.sessionId(), event.userId(), null, null, "FAILED"));
    }

    /** {@code FAILED}여도 {@code reportId}·{@code totalScore} 키를 빼지 않고 {@code null}로 보낸다 (설계 문서 3-3의 2-3). */
    private record ReportFailedPayload(
            Long sessionId, Long userId, Long reportId, BigDecimal totalScore, String status) {}
}
