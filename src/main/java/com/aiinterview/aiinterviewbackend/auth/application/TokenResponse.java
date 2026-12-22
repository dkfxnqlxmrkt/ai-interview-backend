package com.aiinterview.aiinterviewbackend.auth.application;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Duration;

/**
 * 로그인·재발급 응답. Refresh Token은 본문에 넣지 않고 쿠키로만 준다 (설계 문서 3-2의 1-1).
 *
 * @param expiresIn Access Token 만료까지 남은 초
 * @param refreshToken 쿠키에 담을 Refresh Token 원문
 * @param refreshTokenMaxAge 쿠키 {@code Max-Age}. 로그인 상태 유지를 고르지 않았으면 null(세션 쿠키)
 */
public record TokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        @JsonIgnore String refreshToken,
        @JsonIgnore Duration refreshTokenMaxAge) {

    public static TokenResponse bearer(
            String accessToken, long expiresIn, String refreshToken, Duration refreshTokenMaxAge) {
        return new TokenResponse(accessToken, "Bearer", expiresIn, refreshToken, refreshTokenMaxAge);
    }
}
