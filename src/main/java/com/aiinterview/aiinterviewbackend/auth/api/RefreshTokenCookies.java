package com.aiinterview.aiinterviewbackend.auth.api;

import com.aiinterview.aiinterviewbackend.auth.application.TokenResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** Refresh Token 쿠키 설정·삭제 (설계 문서 3-2의 1-1 "쿠키"). 쿠키 속성은 이 클래스에만 둔다. */
@Component
public class RefreshTokenCookies {

    public static final String NAME = "ais_refresh_token";
    private static final String PATH = "/api/v1/auth";

    private final boolean secure;

    public RefreshTokenCookies(@Value("${app.auth.refresh-cookie.secure}") boolean secure) {
        this.secure = secure;
    }

    /** 응답에 새 Refresh Token 쿠키를 싣고 본문(Access Token)을 돌려준다. */
    public TokenResponse write(HttpServletResponse response, TokenResponse tokens) {
        ResponseCookie.ResponseCookieBuilder cookie = base(tokens.refreshToken());
        if (tokens.refreshTokenMaxAge() != null) {
            cookie.maxAge(tokens.refreshTokenMaxAge());
        }
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.build().toString());
        return tokens;
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(
                HttpHeaders.SET_COOKIE, base("").maxAge(Duration.ZERO).build().toString());
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .path(PATH)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict");
    }
}
