package com.aiinterview.aiinterviewbackend.user.domain;

/** 회원 탈퇴로 사용자를 지웠다. Kafka {@code user.withdrawn}의 payload다. 면접 쪽이 받아 면접 기록을 지우고, 알림 서비스가 열린 SSE 연결을 닫는다. */
public record UserWithdrawnEvent(Long userId) {}
