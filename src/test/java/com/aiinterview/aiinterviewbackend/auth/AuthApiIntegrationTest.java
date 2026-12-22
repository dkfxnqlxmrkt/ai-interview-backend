package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.RefreshCookies;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class AuthApiIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 회원가입_로그인_후_내_정보를_조회한다() throws Exception {
        String loginId = uniqueLoginId();
        signup(loginId, "password123", loginId + "@example.com")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").isNumber());

        JsonNode tokens = login(loginId, "password123");
        assertThat(tokens.get("tokenType").asString()).isEqualTo("Bearer");
        assertThat(tokens.get("expiresIn").asLong()).isEqualTo(1800);

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, bearer(tokens)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(loginId + "@example.com"))
                .andExpect(jsonPath("$.role").value("ROLE_USER"));
    }

    @Test
    void 중복_아이디로_가입하면_409() throws Exception {
        String loginId = uniqueLoginId();
        signup(loginId, "password123", loginId + "@example.com").andExpect(status().isCreated());

        signup(loginId, "password123", "other-" + loginId + "@example.com")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_LOGIN_ID"));
    }

    @Test
    void 입력값_검증_실패시_필드_오류를_반환한다() throws Exception {
        signup("a!", "short", "not-an-email")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.fieldErrors.length()").value(3))
                .andExpect(jsonPath("$.traceId").isString());
    }

    @Test
    void 비밀번호가_틀리면_401() throws Exception {
        String loginId = uniqueLoginId();
        signup(loginId, "password123", loginId + "@example.com");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("loginId", loginId, "password", "wrong-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void 토큰_없이_보호된_API를_호출하면_401_JSON() throws Exception {
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/v1/users/me"))
                .andExpect(header().exists("X-Trace-Id"));
    }

    @Test
    void 잘못된_토큰이면_INVALID_TOKEN() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void 일반_사용자가_관리자_API를_호출하면_403() throws Exception {
        JsonNode tokens = signupAndLogin();

        mockMvc.perform(get("/api/v1/admin/users").header(HttpHeaders.AUTHORIZATION, bearer(tokens)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void 재발급하면_Refresh_Token_쿠키가_교체되고_이전_토큰_재사용시_전체_폐기된다() throws Exception {
        String first = RefreshCookies.value(signupAndLoginResult());

        MvcResult refreshed = refresh(first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();
        String second = RefreshCookies.value(refreshed);
        assertThat(second).isNotBlank().isNotEqualTo(first);

        // 이미 교체된(폐기된) 토큰을 유예가 지난 뒤 재사용 → 탈취로 간주
        expireReuseGrace(first);
        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        // 정상 발급받았던 최신 토큰도 함께 폐기됨
        refresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void 쿠키_없이_재발급하면_401() throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void 로그아웃하면_쿠키를_지우고_Refresh_Token을_사용할_수_없다() throws Exception {
        String refreshToken = RefreshCookies.value(signupAndLoginResult());

        mockMvc.perform(post("/api/v1/auth/logout").cookie(RefreshCookies.of(refreshToken)))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(RefreshTokenCookies.NAME, 0))
                .andExpect(cookie().value(RefreshTokenCookies.NAME, ""));

        refresh(refreshToken).andExpect(status().isUnauthorized());
    }

    @Test
    void 쿠키_없이_로그아웃해도_204() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(RefreshTokenCookies.NAME, 0));
    }

    @Test
    void 내_정보를_부분_수정한다() throws Exception {
        JsonNode tokens = signupAndLogin();

        mockMvc.perform(patch("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokens))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "새이름", "birthDate", "1995-03-01"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("새이름"))
                .andExpect(jsonPath("$.birthDate").value("1995-03-01"))
                .andExpect(jsonPath("$.email").isString());
    }

    private JsonNode signupAndLogin() throws Exception {
        return jsonMapper.readTree(signupAndLoginResult().getResponse().getContentAsString());
    }

    private MvcResult signupAndLoginResult() throws Exception {
        String loginId = uniqueLoginId();
        signup(loginId, "password123", loginId + "@example.com").andExpect(status().isCreated());
        return mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("loginId", loginId, "password", "password123"))))
                .andExpect(status().isOk())
                .andReturn();
    }

    /** 재발급으로 교체된 시각을 유예(10초)보다 앞으로 당긴다. */
    private void expireReuseGrace(String refreshToken) {
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET revoked_at = revoked_at - INTERVAL '1 minute'"
                        + " WHERE token_hash = encode(sha256(convert_to(?, 'UTF8')), 'hex')",
                refreshToken);
    }

    private ResultActions signup(String loginId, String password, String email) throws Exception {
        TestUsers.markEmailVerified(jdbcTemplate, email);
        return mockMvc.perform(post("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("loginId", loginId, "password", password, "name", "테스터", "email", email))));
    }

    private JsonNode login(String loginId, String password) throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("loginId", loginId, "password", password))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(body);
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(RefreshCookies.of(refreshToken)));
    }

    private String bearer(JsonNode tokens) {
        return "Bearer " + tokens.get("accessToken").asString();
    }

    private String json(Object value) {
        return jsonMapper.writeValueAsString(value);
    }

    private static String uniqueLoginId() {
        return "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
