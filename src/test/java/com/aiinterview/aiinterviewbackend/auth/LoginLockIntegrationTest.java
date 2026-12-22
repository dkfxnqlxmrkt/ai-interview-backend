package com.aiinterview.aiinterviewbackend.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.time.LocalDateTime;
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

/** 일반 로그인 연속 실패 잠금 정책 (5회 실패 시 잠금, 30분 후 자동 해제, 관리자 해제). */
@IntegrationTest
class LoginLockIntegrationTest {

    private static final String PASSWORD = "password123";
    private static final String WRONG_PASSWORD = "wrong-password";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 다섯_번_연속_실패하면_잠기고_관리자가_해제하면_다시_로그인된다() throws Exception {
        String loginId = signup();
        failLogin(loginId, 4, "INVALID_CREDENTIALS");

        login(loginId, WRONG_PASSWORD)
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
        login(loginId, PASSWORD)
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        mockMvc.perform(patch("/api/v1/admin/users/{userId}/unlock", userIdOf(loginId))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAccessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginId").value(loginId))
                .andExpect(jsonPath("$.locked").value(false))
                .andExpect(jsonPath("$.lockedAt").doesNotExist());

        login(loginId, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 잠금_시간이_지나면_자동_해제되어_로그인된다() throws Exception {
        String loginId = signup();
        failLogin(loginId, 5, null);
        login(loginId, PASSWORD).andExpect(status().isLocked());

        jdbcTemplate.update(
                "UPDATE user_credentials SET locked_at = ? WHERE login_id = ?",
                LocalDateTime.now().minusMinutes(31),
                loginId);

        login(loginId, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 자동_해제되면_실패_횟수도_초기화된다() throws Exception {
        String loginId = signup();
        failLogin(loginId, 5, null);
        jdbcTemplate.update(
                "UPDATE user_credentials SET locked_at = ? WHERE login_id = ?",
                LocalDateTime.now().minusMinutes(31),
                loginId);

        // 해제 직후 한 번 틀려도 바로 다시 잠기지 않는다.
        login(loginId, WRONG_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        login(loginId, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 로그인에_성공하면_연속_실패_횟수가_초기화된다() throws Exception {
        String loginId = signup();
        failLogin(loginId, 4, "INVALID_CREDENTIALS");
        login(loginId, PASSWORD).andExpect(status().isOk());

        failLogin(loginId, 4, "INVALID_CREDENTIALS");
        login(loginId, PASSWORD).andExpect(status().isOk());
    }

    private void failLogin(String loginId, int times, String expectedLastCode) throws Exception {
        ResultActions last = null;
        for (int i = 0; i < times; i++) {
            last = login(loginId, WRONG_PASSWORD);
        }
        if (expectedLastCode != null) {
            last.andExpect(jsonPath("$.code").value(expectedLastCode));
        }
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
        String body = login(loginId, PASSWORD)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode tokens = jsonMapper.readTree(body);
        return tokens.get("accessToken").asString();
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
