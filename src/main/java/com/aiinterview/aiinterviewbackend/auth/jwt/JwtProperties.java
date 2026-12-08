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
 * @param refreshTokenTtl Refresh Token 유효 기간
 */
@ConfigurationProperties("app.auth.jwt")
public record JwtProperties(String secret, String issuer, Duration accessTokenTtl, Duration refreshTokenTtl) {

    private static final int MIN_SECRET_BYTES = 32;

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("app.auth.jwt.secret은 32바이트 이상이어야 합니다. (JWT_SECRET 환경변수 확인)");
        }
    }
}
