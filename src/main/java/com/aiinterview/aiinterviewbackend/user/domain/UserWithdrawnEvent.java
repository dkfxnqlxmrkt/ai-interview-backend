package com.aiinterview.aiinterviewbackend.user.domain;

/** 회원 탈퇴로 사용자를 지웠다. 커밋된 뒤 Kafka {@code user.withdrawn}의 본문으로 발행하고, 알림 서비스가 받아 열린 SSE 연결을 닫는다. */
public record UserWithdrawnEvent(Long userId) {}
