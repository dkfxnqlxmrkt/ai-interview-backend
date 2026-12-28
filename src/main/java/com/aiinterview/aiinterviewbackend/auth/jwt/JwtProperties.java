package com.aiinterview.aiinterviewbackend.auth.jwt;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 설정 ({@code app.auth.jwt}).
 *
 * @param privateKey RS256 서명 개인키 (RSA 2048비트 이상, PKCS#8 DER의 Base64). 형식은 {@link JwtConfig}가 검사한다
 * @param additionalPublicKeys 키 교체 때 함께 받는 공개키 (X.509 SubjectPublicKeyInfo DER의 Base64)
 * @param issuer 토큰 발급자 ({@code iss})
 * @param accessTokenTtl Access Token 유효 기간
 * @param refreshToken Refresh Token 유지 시간. 로그인 상태 유지 여부별로 다르다 (설계 문서 3-2의 1-1)
 */
@ConfigurationProperties("app.auth.jwt")
public record JwtProperties(
        String privateKey,
        List<String> additionalPublicKeys,
        String issuer,
        Duration accessTokenTtl,
        RefreshToken refreshToken) {

    /** 개인키가 로그에 남지 않게 record 기본 구현(모든 값 출력)을 막는다. */
    @Override
    public String toString() {
        return "JwtProperties[issuer=" + issuer + "]";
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
