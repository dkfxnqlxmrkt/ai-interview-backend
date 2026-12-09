package com.aiinterview.aiinterviewbackend.interview.domain;

/**
 * 면접이 종료돼 종합 리포트 생성을 요청하는 도메인 이벤트. 필드는 Kafka {@code interview.completed}의 payload와 같다 (설계 문서
 * 3-3의 2-2).
 *
 * <p>재분석 요청(세션이 {@code FAILED}이거나 오래 {@code ANALYZING})일 때도 다시 발행한다. Kafka 메시지의 {@code eventId}는 발행할 때마다
 * 새로 만든다.
 *
 * @param totalQuestions 분석 대상 문항 수 ({@code SKIPPED} 제외 = 답변한 문항 수)
 */
public record InterviewCompletedEvent(
        Long sessionId, Long userId, Occupation occupation, Experience experience, int totalQuestions) {}
