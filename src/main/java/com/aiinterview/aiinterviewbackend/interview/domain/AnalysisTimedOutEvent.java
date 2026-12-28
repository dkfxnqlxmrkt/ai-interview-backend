package com.aiinterview.aiinterviewbackend.interview.domain;

/**
 * 분석 타임아웃으로 세션이 {@code FAILED}가 됐음을 알리는 도메인 이벤트 (설계 문서 3-3의 4-4). 상태를 바꾼 트랜잭션 안에서 발행하며,
 * 커밋된 뒤 Kafka {@code report.generated}({@code status: FAILED})로 나간다.
 */
public record AnalysisTimedOutEvent(Long sessionId, Long userId) {}
