package com.aiinterview.aiinterviewbackend.interview.domain;

/**
 * 답변이 저장됐음을 알리는 도메인 이벤트. 필드는 Kafka {@code answer.submitted}의 payload와 같다 (설계 문서 3-3의 2-1).
 *
 * <p>답변을 저장한 트랜잭션 안에서 발행하며, 커밋된 뒤에만 Kafka로 발행된다(AFTER_COMMIT 리스너, AIS-19). {@code eventId}·{@code
 * traceId}·{@code occurredAt}은 Kafka 메시지를 만들 때 붙인다.
 */
public record AnswerSubmittedEvent(
        Long sessionId,
        Long userId,
        Long qaLogId,
        int step,
        Occupation occupation,
        Experience experience,
        String questionText,
        String answerText) {}
