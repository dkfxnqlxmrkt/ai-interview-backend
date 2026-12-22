package com.aiinterview.aiinterviewbackend.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** 통합 테스트용 사용자 생성. 공유 DB이므로 아이디·이메일은 매번 다르게 만든다. */
public final class TestUsers {

    private static final String PASSWORD = "password123";

    private TestUsers() {}

    /** @param authorization {@code Authorization} 헤더 값 ({@code Bearer ...}) */
    public record TestUser(Long id, String authorization) {}

    /**
     * 가입 이메일 인증을 마친 상태로 만든다. 가입 API·{@code AuthService.signup}은 인증을 마친 이메일만 받는다. 인증 흐름 자체는
     * {@code EmailVerificationIntegrationTest}에서 확인한다.
     */
    public static void markEmailVerified(JdbcTemplate jdbcTemplate, String email) {
        jdbcTemplate.update("""
                INSERT INTO email_verifications (email, purpose, code_hash, expires_at, sent_at, verified_at)
                VALUES (?, 'SIGNUP', 'test', NOW() + INTERVAL '10 minutes', NOW(), NOW())
                ON CONFLICT (email, purpose) DO UPDATE SET verified_at = NOW()
                """, email);
    }

    /** 일반 회원가입 후 로그인한다. */
    public static TestUser signupAndLogin(MockMvc mockMvc, JsonMapper jsonMapper, JdbcTemplate jdbcTemplate)
            throws Exception {
        String loginId = "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        markEmailVerified(jdbcTemplate, loginId + "@example.com");
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "loginId",
                                loginId,
                                "password",
                                PASSWORD,
                                "name",
                                "테스터",
                                "email",
                                loginId + "@example.com"))))
                .andExpect(status().isCreated());
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("loginId", loginId, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        Long userId = jdbcTemplate.queryForObject(
                "SELECT user_idx FROM user_credentials WHERE login_id = ?", Long.class, loginId);
        return new TestUser(
                userId, "Bearer " + jsonMapper.readTree(body).get("accessToken").asString());
    }
}
