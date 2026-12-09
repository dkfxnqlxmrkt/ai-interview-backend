package com.aiinterview.aiinterviewbackend.interview.domain;

/**
 * 분석 타임아웃으로 세션이 {@code FAILED}가 됐음을 알리는 도메인 이벤트 (설계 문서 3-3의 4-4). 상태를 바꾼 트랜잭션 안에서 발행하며, 알림 기능이
 * 커밋된 뒤 SSE {@code REPORT_FAILED}를 보낸다.
 */
public record AnalysisTimedOutEvent(Long sessionId, Long userId) {}
