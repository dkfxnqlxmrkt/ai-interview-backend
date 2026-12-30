package com.aiinterview.aiinterviewbackend.support;

import java.util.concurrent.ThreadLocalRandom;

/** 통합 테스트용 로그인한 사용자. 회원은 계정 서비스에만 있으므로 번호만 정한다. 공유 DB이므로 번호는 매번 다르게 만든다. */
public final class TestUsers {

    private TestUsers() {}

    /** @param authorization {@code Authorization} 헤더 값 ({@code Bearer ...}) */
    public record TestUser(Long id, String authorization) {}

    public static TestUser login() {
        long id = newId();
        return new TestUser(id, "Bearer " + AccountStub.token(id));
    }

    public static long newId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, 1_000_000_000_000L);
    }
}
