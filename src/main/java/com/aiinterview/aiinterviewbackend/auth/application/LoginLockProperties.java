package com.aiinterview.aiinterviewbackend.auth.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 일반 로그인 잠금 설정 ({@code app.auth.login-lock}).
 *
 * @param maxFailedAttempts 연속 실패 허용 횟수. 이 횟수에 도달하면 잠근다.
 * @param duration 잠금 유지 시간. 지나면 다음 로그인 시도 때 자동 해제된다.
 */
@ConfigurationProperties("app.auth.login-lock")
public record LoginLockProperties(int maxFailedAttempts, Duration duration) {

    public LoginLockProperties {
        if (maxFailedAttempts < 1) {
            throw new IllegalArgumentException("app.auth.login-lock.max-failed-attempts는 1 이상이어야 합니다.");
        }
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("app.auth.login-lock.duration은 0보다 커야 합니다.");
        }
    }
}
