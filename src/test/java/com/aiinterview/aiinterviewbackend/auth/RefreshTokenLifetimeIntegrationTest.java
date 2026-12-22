package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/**
 * Refresh Token 유지 시간(미사용 만료·최대 기한)과 만료 토큰 정리 (설계 문서 3-2의 1-1, AIS-86).
 *
 * <p>시간은 DB 값을 직접 당겨 흐른 것으로 만든다. {@code expires_at <= max_expires_at} CHECK가 있으므로 최대 기한을 당기면 미사용 만료도 같이 당긴다.
 */
@IntegrationTest
class RefreshTokenLifetimeIntegrationTest {

    private static final String PASSWORD = "password123";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TokenService tokenService;

    record Row(boolean rememberMe, LocalDateTime createdAt, LocalDateTime expiresAt, LocalDateTime maxExpiresAt) {}

    @Test
    void rememberMe를_생략하면_유지하지_않는_것으로_미사용_2시간_최대_12시간이다() throws Exception {
        String refreshToken = login(signup(), null);

        Row row = row(refreshToken);
        assertThat(row.rememberMe()).isFalse();
        assertDuration(row.createdAt(), row.expiresAt(), Duration.ofHours(2));
        assertDuration(row.createdAt(), row.maxExpiresAt(), Duration.ofHours(12));
    }

    @Test
    void rememberMe가_참이면_미사용_1일_최대_7일이다() throws Exception {
        String refreshToken = login(signup(), true);

        Row row = row(refreshToken);
        assertThat(row.rememberMe()).isTrue();
        assertDuration(row.createdAt(), row.expiresAt(), Duration.ofDays(1));
        assertDuration(row.createdAt(), row.maxExpiresAt(), Duration.ofDays(7));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 미사용_만료가_지나면_재발급을_거절한다(boolean rememberMe) throws Exception {
        String refreshToken = login(signup(), rememberMe);
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = NOW() - INTERVAL '1 second' WHERE token_hash = " + HASH,
                refreshToken);

        refresh(refreshToken)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 재발급해도_최대_기한은_늘지_않고_지나면_재발급을_거절한다(boolean rememberMe) throws Exception {
        String first = login(signup(), rememberMe);
        LocalDateTime maxExpiresAt = row(first).maxExpiresAt();

        String second = refreshOk(first);
        Row secondRow = row(second);
        assertThat(secondRow.rememberMe()).isEqualTo(rememberMe);
        assertThat(secondRow.maxExpiresAt()).isEqualTo(maxExpiresAt);

        // 최대 기한 1분 전: 재발급은 되지만 미사용 만료가 최대 기한을 넘지 않는다.
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = NOW() + INTERVAL '1 minute',"
                        + " max_expires_at = NOW() + INTERVAL '1 minute' WHERE token_hash = " + HASH,
                second);
        LocalDateTime nearMax = row(second).maxExpiresAt();
        String third = refreshOk(second);
        Row thirdRow = row(third);
        assertThat(thirdRow.maxExpiresAt()).isEqualTo(nearMax);
        assertThat(thirdRow.expiresAt()).isEqualTo(nearMax);

        // 최대 기한이 지남
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = NOW() - INTERVAL '1 second',"
                        + " max_expires_at = NOW() - INTERVAL '1 second' WHERE token_hash = " + HASH,
                third);
        refresh(third)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void 정리는_만료된_토큰만_지우고_폐기됐지만_만료_전인_토큰으로_재사용을_탐지한다() throws Exception {
        Long userId = signup();
        String rotated = login(userId, false);
        String current = refreshOk(rotated); // rotated는 폐기됐지만 만료 전
        String expired = login(userId, false);
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = NOW() - INTERVAL '1 second' WHERE token_hash = " + HASH,
                expired);

        assertThat(tokenService.deleteExpired(LocalDateTime.now())).isPositive();

        assertThat(exists(expired)).isFalse();
        assertThat(exists(rotated)).isTrue();
        assertThat(exists(current)).isTrue();
        refresh(rotated)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        refresh(current).andExpect(status().isUnauthorized());
    }

    /** 토큰 원문으로 행을 찾는다. 서버는 SHA-256 hex만 저장한다. */
    private static final String HASH = "encode(sha256(convert_to(?, 'UTF8')), 'hex')";

    private Row row(String refreshToken) {
        return jdbcTemplate.queryForObject(
                "SELECT remember_me, created_at, expires_at, max_expires_at FROM refresh_tokens WHERE token_hash = "
                        + HASH,
                (rs, i) -> new Row(
                        rs.getBoolean(1),
                        rs.getTimestamp(2).toLocalDateTime(),
                        rs.getTimestamp(3).toLocalDateTime(),
                        rs.getTimestamp(4).toLocalDateTime()),
                refreshToken);
    }

    private boolean exists(String refreshToken) {
        return jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM refresh_tokens WHERE token_hash = " + HASH, Long.class, refreshToken)
                == 1;
    }

    private static void assertDuration(LocalDateTime from, LocalDateTime to, Duration expected) {
        assertThat(Duration.between(from, to).toSeconds()).isCloseTo(expected.toSeconds(), within(5L));
    }

    private Long signup() throws Exception {
        String loginId = "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String email = loginId + "@example.com";
        TestUsers.markEmailVerified(jdbcTemplate, email);
        String body = mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("loginId", loginId, "password", PASSWORD, "name", "테스터", "email", email))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(body).get("userId").asLong();
    }

    private String login(Long userId, Boolean rememberMe) throws Exception {
        String loginId = jdbcTemplate.queryForObject(
                "SELECT login_id FROM user_credentials WHERE user_idx = ?", String.class, userId);
        Map<String, Object> request = new HashMap<>(Map.of("loginId", loginId, "password", PASSWORD));
        if (rememberMe != null) {
            request.put("rememberMe", rememberMe);
        }
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(body).get("refreshToken").asString();
    }

    private String refreshOk(String refreshToken) throws Exception {
        String body = refresh(refreshToken)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(body).get("refreshToken").asString();
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("refreshToken", refreshToken))));
    }
}
