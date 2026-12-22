package com.aiinterview.aiinterviewbackend.support;

import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MvcResult;

/** 통합 테스트용 Refresh Token 쿠키(ais_refresh_token) 읽기·만들기. */
public final class RefreshCookies {

    private RefreshCookies() {}

    /** 응답이 설정한 Refresh Token. 쿠키가 없으면 null. */
    public static String value(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(RefreshTokenCookies.NAME);
        return cookie == null ? null : cookie.getValue();
    }

    /** 요청에 실을 Refresh Token 쿠키. */
    public static Cookie of(String refreshToken) {
        return new Cookie(RefreshTokenCookies.NAME, refreshToken);
    }
}
