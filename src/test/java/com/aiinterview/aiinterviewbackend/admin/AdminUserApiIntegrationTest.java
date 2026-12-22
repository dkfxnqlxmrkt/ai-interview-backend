package com.aiinterview.aiinterviewbackend.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class AdminUserApiIntegrationTest {

    private static final String PASSWORD = "password123";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 사용자_목록을_가입일_내림차순으로_페이징_조회하고_잠금_상태를_표시한다() throws Exception {
        String lockedLoginId = signup();
        for (int i = 0; i < 5; i++) {
            login(lockedLoginId, "wrong-password");
        }
        String adminToken = adminAccessToken();

        String body = mockMvc.perform(get("/api/v1/admin/users")
                        .param("page", "0")
                        .param("size", "100")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").isNumber())
                .andExpect(jsonPath("$.totalPages").isNumber())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode content = jsonMapper.readTree(body).get("content");
        // 방금 가입한 관리자가 가장 최근 사용자
        assertThat(content.get(0).get("role").asString()).isEqualTo("ROLE_ADMIN");

        JsonNode locked = findByLoginId(content, lockedLoginId);
        assertThat(locked.get("locked").asBoolean()).isTrue();
        assertThat(locked.get("lockedAt").isNull()).isFalse();
        assertThat(locked.get("email").asString()).isEqualTo(lockedLoginId + "@example.com");
        assertThat(locked.get("role").asString()).isEqualTo("ROLE_USER");
    }

    @Test
    void 기본_페이지_크기는_20() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users").header(HttpHeaders.AUTHORIZATION, adminAccessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void 페이지_크기가_100을_넘으면_400() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users")
                        .param("size", "101")
                        .header(HttpHeaders.AUTHORIZATION, adminAccessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("size"));
    }

    @Test
    void 페이지_번호가_너무_커서_offset이_int_범위를_넘으면_400() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users")
                        .param("page", "21474836")
                        .param("size", "100")
                        .header(HttpHeaders.AUTHORIZATION, adminAccessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void 페이지_번호가_숫자가_아니면_400() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users")
                        .param("page", "abc")
                        .header(HttpHeaders.AUTHORIZATION, adminAccessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void 잠기지_않은_사용자를_해제해도_200() throws Exception {
        String loginId = signup();

        mockMvc.perform(patch("/api/v1/admin/users/{userId}/unlock", userIdOf(loginId))
                        .header(HttpHeaders.AUTHORIZATION, adminAccessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userIdOf(loginId)))
                .andExpect(jsonPath("$.locked").value(false));
    }

    @Test
    void 없는_사용자를_해제하면_404() throws Exception {
        mockMvc.perform(patch("/api/v1/admin/users/{userId}/unlock", Long.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, adminAccessToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
    }

    @Test
    void 일반_사용자가_잠금_해제를_호출하면_403() throws Exception {
        String loginId = signup();
        String userToken = "Bearer " + accessToken(loginId);

        mockMvc.perform(patch("/api/v1/admin/users/{userId}/unlock", userIdOf(loginId))
                        .header(HttpHeaders.AUTHORIZATION, userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void 토큰_없이_관리자_API를_호출하면_401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mockMvc.perform(patch("/api/v1/admin/users/{userId}/unlock", 1L))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    private JsonNode findByLoginId(JsonNode content, String loginId) {
        for (JsonNode user : content) {
            if (loginId.equals(user.get("loginId").asString(null))) {
                return user;
            }
        }
        throw new AssertionError("사용자 목록에 없음: " + loginId);
    }

    private String signup() throws Exception {
        String loginId = "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        TestUsers.markEmailVerified(jdbcTemplate, loginId + "@example.com");
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "loginId",
                                loginId,
                                "password",
                                PASSWORD,
                                "name",
                                "테스터",
                                "email",
                                loginId + "@example.com"))))
                .andExpect(status().isCreated());
        return loginId;
    }

    /** 새 사용자를 만들어 DB에서 관리자로 지정한 뒤 로그인한다. (운영의 관리자 지정 절차와 같음) */
    private String adminAccessToken() throws Exception {
        String loginId = signup();
        jdbcTemplate.update("UPDATE users SET role = 'ROLE_ADMIN' WHERE idx = ?", userIdOf(loginId));
        return "Bearer " + accessToken(loginId);
    }

    private String accessToken(String loginId) throws Exception {
        String body = login(loginId, PASSWORD)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(body).get("accessToken").asString();
    }

    private Long userIdOf(String loginId) {
        return jdbcTemplate.queryForObject(
                "SELECT user_idx FROM user_credentials WHERE login_id = ?", Long.class, loginId);
    }

    private ResultActions login(String loginId, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("loginId", loginId, "password", password))));
    }

    private String json(Object value) {
        return jsonMapper.writeValueAsString(value);
    }
}
