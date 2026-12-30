package com.aiinterview.aiinterviewbackend.support;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** 계정 서비스 대역. JWKS를 내려주고 Access Token을 만든다. 서명 키는 커밋하지 않고 테스트 JVM마다 새로 만든다. */
@TestConfiguration(proxyBeanMethods = false)
public class AccountStub {

    public static final String JWKS_PATH = "/.well-known/jwks.json";
    public static final RSAKey KEY = generateKey();

    private static final WireMockServer SERVER = new WireMockServer(options().dynamicPort());

    static {
        SERVER.start();
        serveKeys(SERVER, KEY);
    }

    @Bean
    DynamicPropertyRegistrar accountProperties() {
        return registry -> registry.add("app.account.base-url", SERVER::baseUrl);
    }

    public static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyIDFromThumbprint(true).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void serveKeys(WireMockServer server, RSAKey... keys) {
        server.stubFor(get(JWKS_PATH)
                .willReturn(
                        okJson(new JWKSet(List.<JWK>of(keys)).toPublicJWKSet().toString())));
    }

    public static String token(long userId) {
        return token(KEY, claims(userId));
    }

    /** 계정 서비스의 {@code AccessTokenIssuer}와 같은 형식의 토큰 */
    public static String token(RSAKey key, JWTClaimsSet.Builder claims) {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims.build());
        try {
            jwt.sign(new RSASSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    public static JWTClaimsSet.Builder claims(long userId) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer("ai-interview")
                .subject(String.valueOf(userId))
                .claim("role", "ROLE_USER")
                .issueTime(Date.from(now.minusSeconds(300)))
                .expirationTime(Date.from(now.plusSeconds(1800)));
    }
}
