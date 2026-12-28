package com.aiinterview.aiinterviewbackend.user.domain;

/** 회원 탈퇴로 사용자를 지웠다. 커밋된 뒤 메모리에 남은 연결(SSE)을 닫고, Kafka {@code user.withdrawn}의 본문으로 발행한다. */
public record UserWithdrawnEvent(Long userId) {}
