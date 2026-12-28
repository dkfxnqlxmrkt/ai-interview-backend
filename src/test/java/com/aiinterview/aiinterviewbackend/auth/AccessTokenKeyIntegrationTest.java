package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.JwtTestKeys;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** Access Token의 RS256 서명·검증과 JWKS (설계 문서 3-2의 1-1). */
@IntegrationTest
class AccessTokenKeyIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    TestUsers.TestUser user;

    @BeforeEach
    void signup() throws Exception {
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
    }

    @Test
    void 발급한_토큰은_RS256이고_JWKS의_공개키만으로_검증된다() throws Exception {
        String token = user.authorization().substring("Bearer ".length());
        JWKSet jwks = JWKSet.parse(jwksBody());

        JWSHeader header = SignedJWT.parse(token).getHeader();
        assertThat(header.getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
        assertThat(header.getKeyID()).isEqualTo(JwtTestKeys.CURRENT.getKeyID());
        assertThat(jwks.getKeyByKeyId(header.getKeyID())).isNotNull();
        assertThat(NimbusJwtDecoder.withJwkSource(new ImmutableJWKSet<>(jwks))
                        .build()
                        .decode(token)
                        .getSubject())
                .isEqualTo(String.valueOf(user.id()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void JWKS는_현재_키와_추가_키의_공개_부분만_내보낸다() throws Exception {
        Map<String, Object> body = jsonMapper.readValue(jwksBody(), Map.class);

        assertThat(body).containsOnlyKeys("keys");
        List<Map<String, Object>> keys = (List<Map<String, Object>>) body.get("keys");
        assertThat(keys)
                .extracting(key -> key.get("kid"))
                .containsExactly(JwtTestKeys.CURRENT.getKeyID(), JwtTestKeys.PREVIOUS.getKeyID());
        // 개인키 필드(d, p, q, dp, dq, qi)가 없다
        assertThat(keys)
                .allSatisfy(key -> assertThat(key)
                        .containsOnlyKeys("kty", "kid", "use", "alg", "n", "e")
                        .containsEntry("kty", "RSA")
                        .containsEntry("use", "sig")
                        .containsEntry("alg", "RS256"));
    }

    @Test
    void 추가_공개키로_등록한_이전_키의_토큰은_통과한다() throws Exception {
        callMe(rs256(JwtTestKeys.PREVIOUS, JwtTestKeys.PREVIOUS.getKeyID(), claims()))
                .andExpect(status().isOk());
    }

    @Test
    void 등록하지_않은_키로_서명한_토큰은_401() throws Exception {
        RSAKey other = JwtTestKeys.generate(2048);

        expectInvalid(rs256(other, other.getKeyID(), claims()));
        // 현재 키의 kid를 붙여도 서명이 맞지 않는다
        expectInvalid(rs256(other, JwtTestKeys.CURRENT.getKeyID(), claims()));
    }

    @Test
    void HS256_토큰은_401() throws Exception {
        expectInvalid(hs256("legacy-jwt-secret-key-must-be-at-least-32-bytes".getBytes()));
        // 알고리즘 혼동 공격: 공개키 바이트를 HMAC 키로 쓴다
        expectInvalid(hs256(JwtTestKeys.CURRENT.toRSAPublicKey().getEncoded()));
    }

    @Test
    void 서명이_없는_토큰은_401() throws Exception {
        expectInvalid(new PlainJWT(claims().build()).serialize());
    }

    @Test
    void 발급자가_다르거나_만료된_토큰은_401() throws Exception {
        String kid = JwtTestKeys.CURRENT.getKeyID();
        // 같은 방법으로 만든 정상 토큰은 통과한다
        callMe(rs256(JwtTestKeys.CURRENT, kid, claims())).andExpect(status().isOk());

        expectInvalid(rs256(JwtTestKeys.CURRENT, kid, claims().issuer("other")));
        expectInvalid(rs256(
                JwtTestKeys.CURRENT,
                kid,
                claims().expirationTime(Date.from(Instant.now().minusSeconds(120)))));
    }

    private JWTClaimsSet.Builder claims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer("ai-interview")
                .subject(String.valueOf(user.id()))
                .claim("role", "ROLE_USER")
                .issueTime(Date.from(now.minusSeconds(300)))
                .expirationTime(Date.from(now.plusSeconds(300)));
    }

    private static String rs256(RSAKey key, String kid, JWTClaimsSet.Builder claims) throws Exception {
        return sign(JWSAlgorithm.RS256, kid, claims, new RSASSASigner(key));
    }

    private String hs256(byte[] secret) throws Exception {
        return sign(JWSAlgorithm.HS256, JwtTestKeys.CURRENT.getKeyID(), claims(), new MACSigner(secret));
    }

    private static String sign(JWSAlgorithm algorithm, String kid, JWTClaimsSet.Builder claims, JWSSigner signer)
            throws Exception {
        SignedJWT jwt =
                new SignedJWT(new JWSHeader.Builder(algorithm).keyID(kid).build(), claims.build());
        jwt.sign(signer);
        return jwt.serialize();
    }

    private void expectInvalid(String token) throws Exception {
        callMe(token)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    private ResultActions callMe(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private String jwksBody() throws Exception {
        return mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }
}
