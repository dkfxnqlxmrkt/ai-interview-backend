package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.RefreshCookies;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/**
 * Refresh Token 유지 시간(미사용 만료·최대 기한), 쿠키, 재사용 유예, 만료 토큰 정리 (설계 문서 3-2의 1-1, AIS-86).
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
        expireReuseGrace(rotated);
        refresh(rotated)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        refresh(current).andExpect(status().isUnauthorized());
    }

    @Test
    void 유지하면_최대_기한까지_남은_초를_Max_Age로_주는_HttpOnly_쿠키다() throws Exception {
        String setCookie = setCookie(loginResult(signup(), true));

        assertThat(setCookie)
                .startsWith(RefreshTokenCookies.NAME + "=")
                .contains("Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict");
        assertThat(maxAge(setCookie)).isCloseTo(Duration.ofDays(7).toSeconds(), within(5L));
    }

    @Test
    void 유지하지_않으면_Max_Age가_없는_세션_쿠키다() throws Exception {
        String setCookie = setCookie(loginResult(signup(), false));

        assertThat(setCookie)
                .startsWith(RefreshTokenCookies.NAME + "=")
                .contains("Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict")
                .doesNotContain("Max-Age", "Expires");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 재발급도_같은_규칙으로_쿠키를_다시_심는다(boolean rememberMe) throws Exception {
        String first = login(signup(), rememberMe);
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = NOW() + INTERVAL '1 minute',"
                        + " max_expires_at = NOW() + INTERVAL '1 minute' WHERE token_hash = " + HASH,
                first);

        MvcResult result = refresh(first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();

        String setCookie = setCookie(result);
        assertThat(setCookie).contains("HttpOnly", "SameSite=Strict", "Path=/api/v1/auth");
        if (rememberMe) {
            assertThat(maxAge(setCookie)).isBetween(50L, 60L);
        } else {
            assertThat(setCookie).doesNotContain("Max-Age");
        }
    }

    @Test
    void 유예_안에_다시_온_직전_토큰은_새_토큰을_받고_이미_받은_토큰도_그대로_쓸_수_있다() throws Exception {
        String first = login(signup(), true);
        String second = refreshOk(first);

        String again = refreshOk(first);

        assertThat(again).isNotEqualTo(second);
        assertThat(row(again).rememberMe()).isTrue();
        assertThat(row(again).maxExpiresAt()).isEqualTo(row(first).maxExpiresAt());
        refreshOk(second);
        refreshOk(again);
    }

    @Test
    void 유예_재발급은_직전_토큰_하나당_한_번이고_두_번째부터는_전체_폐기한다() throws Exception {
        String first = login(signup(), false);
        String second = refreshOk(first);
        String again = refreshOk(first);

        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        refresh(second).andExpect(status().isUnauthorized());
        refresh(again).andExpect(status().isUnauthorized());
    }

    @Test
    void 로그아웃하면_유예로_갈라진_형제_토큰도_폐기하고_다른_기기는_남긴다() throws Exception {
        Long userId = signup();
        String first = login(userId, false);
        String second = refreshOk(first);
        String again = refreshOk(first);
        String otherDevice = login(userId, false);

        mockMvc.perform(post("/api/v1/auth/logout").cookie(RefreshCookies.of(again)))
                .andExpect(status().isNoContent());

        assertThat(revoked(second)).isTrue();
        refreshOk(otherDevice);
        // 로그아웃으로 폐기된 토큰을 다시 쓰면 재사용 탐지다.
        refresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void 유예가_지난_직전_토큰은_전체_폐기한다() throws Exception {
        String first = login(signup(), false);
        String second = refreshOk(first);
        expireReuseGrace(first);

        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        refresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void 두_단계_이전_토큰은_유예_안이어도_전체_폐기한다() throws Exception {
        String first = login(signup(), false);
        String second = refreshOk(first);
        String third = refreshOk(second);

        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        refresh(third).andExpect(status().isUnauthorized());
    }

    @Test
    void 로그아웃으로_폐기된_토큰은_전체_폐기한다() throws Exception {
        Long userId = signup();
        String loggedOut = login(userId, false);
        String otherDevice = login(userId, false);
        mockMvc.perform(post("/api/v1/auth/logout").cookie(RefreshCookies.of(loggedOut)))
                .andExpect(status().isNoContent());

        refresh(loggedOut).andExpect(status().isUnauthorized());
        refresh(otherDevice).andExpect(status().isUnauthorized());
    }

    @Test
    void 다음_토큰이_로그아웃됐으면_유예_안의_직전_토큰도_전체_폐기한다() throws Exception {
        Long userId = signup();
        String first = login(userId, false);
        String second = refreshOk(first);
        String otherDevice = login(userId, false);
        mockMvc.perform(post("/api/v1/auth/logout").cookie(RefreshCookies.of(second)))
                .andExpect(status().isNoContent());

        refresh(first).andExpect(status().isUnauthorized());
        refresh(otherDevice).andExpect(status().isUnauthorized());
    }

    @Test
    void 유예_안이어도_미사용_만료가_지난_직전_토큰은_거절한다() throws Exception {
        String first = login(signup(), false);
        refreshOk(first);
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = NOW() - INTERVAL '1 second' WHERE token_hash = " + HASH, first);

        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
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

    private boolean revoked(String refreshToken) {
        return jdbcTemplate.queryForObject(
                "SELECT revoked_at IS NOT NULL FROM refresh_tokens WHERE token_hash = " + HASH,
                Boolean.class,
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
        return RefreshCookies.value(loginResult(userId, rememberMe));
    }

    private MvcResult loginResult(Long userId, Boolean rememberMe) throws Exception {
        String loginId = jdbcTemplate.queryForObject(
                "SELECT login_id FROM user_credentials WHERE user_idx = ?", String.class, userId);
        Map<String, Object> request = new HashMap<>(Map.of("loginId", loginId, "password", PASSWORD));
        if (rememberMe != null) {
            request.put("rememberMe", rememberMe);
        }
        return mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();
    }

    private String refreshOk(String refreshToken) throws Exception {
        return RefreshCookies.value(
                refresh(refreshToken).andExpect(status().isOk()).andReturn());
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(RefreshCookies.of(refreshToken)));
    }

    /** 재발급으로 교체된 시각을 재사용 유예(10초)보다 앞으로 당긴다. */
    private void expireReuseGrace(String refreshToken) {
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET revoked_at = revoked_at - INTERVAL '1 minute' WHERE token_hash = " + HASH,
                refreshToken);
    }

    private static String setCookie(MvcResult result) {
        return result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
    }

    private static long maxAge(String setCookie) {
        Matcher matcher = Pattern.compile("Max-Age=(\\d+)").matcher(setCookie);
        assertThat(matcher.find()).as("Max-Age in %s", setCookie).isTrue();
        return Long.parseLong(matcher.group(1));
    }
}
