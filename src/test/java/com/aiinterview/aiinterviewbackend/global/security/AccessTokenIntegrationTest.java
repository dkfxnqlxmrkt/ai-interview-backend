package com.aiinterview.aiinterviewbackend.global.security;

import static com.aiinterview.aiinterviewbackend.support.AccountStub.KEY;
import static com.aiinterview.aiinterviewbackend.support.AccountStub.claims;
import static com.aiinterview.aiinterviewbackend.support.AccountStub.generateKey;
import static com.aiinterview.aiinterviewbackend.support.AccountStub.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 계정 서비스가 발급한 Access Token의 확인과 401 응답 (설계 문서 3-2의 1-1, 1-3). */
@IntegrationTest
class AccessTokenIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";

    @Autowired
    MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_USER", "ROLE_ADMIN"})
    void role_클레임을_권한으로_쓴다(String role) throws Exception {
        call(token(KEY, claims(42).claim("role", role)))
                .andExpect(status().isOk())
                .andExpect(authenticated()
                        .withUsername("42")
                        .withAuthentication(authentication -> assertThat(authentication.getAuthorities())
                                .extracting(GrantedAuthority::getAuthority)
                                .contains(role)
                                .filteredOn(authority -> authority.startsWith("ROLE_"))
                                .hasSize(1)));
    }

    @Test
    void 토큰이_없으면_401_UNAUTHORIZED() throws Exception {
        mockMvc.perform(get(SESSIONS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void 계정이_모르는_키로_서명한_토큰은_401() throws Exception {
        RSAKey other = generateKey();

        expectInvalid(token(other, claims(42)));
        // 계정 키의 kid를 붙여도 서명이 맞지 않는다
        expectInvalid(token(new RSAKey.Builder(other).keyID(KEY.getKeyID()).build(), claims(42)));
    }

    @Test
    void 만료됐거나_발급자가_다른_토큰은_401() throws Exception {
        expectInvalid(
                token(KEY, claims(42).expirationTime(Date.from(Instant.now().minusSeconds(120)))));
        expectInvalid(token(KEY, claims(42).issuer("other")));
    }

    @Test
    void RS256이_아닌_토큰은_401() throws Exception {
        // 알고리즘 혼동 공격: 공개키 바이트를 HMAC 키로 쓴다
        SignedJWT hs256 = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KEY.getKeyID()).build(),
                claims(42).build());
        hs256.sign(new MACSigner(KEY.toRSAPublicKey().getEncoded()));

        expectInvalid(hs256.serialize());
        expectInvalid(new PlainJWT(claims(42).build()).serialize());
        expectInvalid("not-a-jwt");
    }

    @Test
    void 허용한_Origin만_CORS를_통과한다() throws Exception {
        preflight("http://localhost:5173")
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
        preflight("http://evil.example").andExpect(status().isForbidden());
    }

    private ResultActions preflight(String origin) throws Exception {
        return mockMvc.perform(options(SESSIONS)
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,x-trace-id"));
    }

    private void expectInvalid(String token) throws Exception {
        call(token)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    private ResultActions call(String token) throws Exception {
        return mockMvc.perform(get(SESSIONS).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }
}
