package com.aiinterview.aiinterviewbackend.auth.application;

/**
 * 로그인·재발급 응답.
 *
 * @param expiresIn Access Token 만료까지 남은 초
 */
public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {

    public static TokenResponse bearer(String accessToken, String refreshToken, long expiresIn) {
        return new TokenResponse(accessToken, refreshToken, "Bearer", expiresIn);
    }
}
