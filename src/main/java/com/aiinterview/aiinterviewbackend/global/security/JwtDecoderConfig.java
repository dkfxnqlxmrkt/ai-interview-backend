package com.aiinterview.aiinterviewbackend.global.security;

import com.nimbusds.jose.jwk.source.JWKSetBasedJWKSource;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.jwk.source.OutageTolerantJWKSetSource.OutageEvent;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * 계정 서비스의 공개키(JWKS)로 Access Token을 확인한다 (RS256, {@code exp}·{@code iss}. 설계 문서 3-2의 1-1).
 *
 * <p>공개키는 첫 토큰을 확인할 때 받으므로 계정 서비스가 꺼져 있어도 앱이 뜬다.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class JwtDecoderConfig {

    private static final String ISSUER = "ai-interview";

    @Bean
    JwtDecoder jwtDecoder(AccountProperties properties) throws MalformedURLException {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(jwkSource(properties))
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
        return decoder;
    }

    private static JWKSource<SecurityContext> jwkSource(AccountProperties properties) throws MalformedURLException {
        URL url = URI.create(properties.baseUrl() + "/.well-known/jwks.json").toURL();
        long refreshInterval = properties.jwksRefreshInterval().toMillis();
        var keys = (JWKSetBasedJWKSource<SecurityContext>) JWKSourceBuilder.create(
                        url,
                        new DefaultResourceRetriever(
                                (int) properties.connectTimeout().toMillis(),
                                (int) properties.readTimeout().toMillis(),
                                JWKSourceBuilder.DEFAULT_HTTP_SIZE_LIMIT))
                .cache(refreshInterval, JWKSourceBuilder.DEFAULT_CACHE_REFRESH_TIMEOUT)
                .refreshAheadCache(false)
                // 모르는 kid가 오면 바로 다시 받되, 갱신 간격의 1/10(5분이면 30초)마다 두 번까지만 받는다.
                .rateLimited(refreshInterval / 10)
                // 마지막으로 받은 때부터 잰다. 만료 직전에 돌려준 키가 위 캐시에 남아 실제로는 갱신 간격만큼 더 쓸 수 있다.
                .outageTolerant(
                        properties.jwksOutageTolerance().toMillis(),
                        event -> logOutage((OutageEvent<SecurityContext>) event))
                .build();
        return (selector, context) -> {
            try {
                return keys.get(selector, context);
            } catch (RateLimitReachedException e) {
                // 조금 전에 받은 목록에도 없는 kid다. 401이 되도록 가진 키로만 찾는다. 가진 키가 없으면 다시 예외가 나 500이 된다.
                return selector.select(keys.getJWKSetSource()
                        .getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), System.currentTimeMillis(), context));
            }
        };
    }

    private static void logOutage(OutageEvent<SecurityContext> event) {
        log.warn(
                "JWKS refresh failed, using last known keys. remainingMs={}, cause={}",
                event.getRemainingTime(),
                event.getException().toString());
    }
}
