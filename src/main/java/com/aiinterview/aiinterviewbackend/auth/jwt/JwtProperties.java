package com.aiinterview.aiinterviewbackend.auth.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 설정 ({@code app.auth.jwt}).
 *
 * @param secret HS256 서명 키 (32바이트 이상)
 * @param issuer 토큰 발급자 ({@code iss})
 * @param accessTokenTtl Access Token 유효 기간
 * @param refreshToken Refresh Token 유지 시간. 로그인 상태 유지 여부별로 다르다 (설계 문서 3-2의 1-1)
 */
@ConfigurationProperties("app.auth.jwt")
public record JwtProperties(String secret, String issuer, Duration accessTokenTtl, RefreshToken refreshToken) {

    private static final int MIN_SECRET_BYTES = 32;

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("app.auth.jwt.secret은 32바이트 이상이어야 합니다. (JWT_SECRET 환경변수 확인)");
        }
    }

    /**
     * @param rememberMe 로그인 상태 유지를 골랐을 때
     * @param session 고르지 않았을 때 (기본)
     * @param reuseGrace 재발급으로 교체된 직전 토큰을 다시 받아도 재사용으로 보지 않는 시간
     */
    public record RefreshToken(Lifetime rememberMe, Lifetime session, Duration reuseGrace) {

        public Lifetime of(boolean rememberMe) {
            return rememberMe ? this.rememberMe : session;
        }
    }

    /**
     * @param idleTtl 사용(재발급)하지 않으면 만료되는 시간
     * @param maxTtl 로그인부터 최대 유지 시간. 재발급해도 늘어나지 않는다
     */
    public record Lifetime(Duration idleTtl, Duration maxTtl) {}
}
