package com.aiinterview.aiinterviewbackend.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 내부 계정 API (설계 문서 3-2의 4장). 토큰 없이 부른다. */
@IntegrationTest
class InternalUserApiIntegrationTest {

    private static final String CONTACT = "/internal/v1/users/{userId}/contact";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 회원의_이메일과_이름을_돌려준다() throws Exception {
        TestUser user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);

        String body = mockMvc.perform(get(CONTACT, user.id()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        Contracts.assertValid(Contracts.INTERNAL_USER_CONTACT, body);
        JsonNode contact = jsonMapper.readTree(body);
        assertThat(contact.get("email").asString())
                .isEqualTo(
                        jdbcTemplate.queryForObject("SELECT email FROM users WHERE idx = ?", String.class, user.id()));
        assertThat(contact.get("name").asString()).isEqualTo("테스터");
    }

    @Test
    void 없는_회원이면_404_USER_NOT_FOUND() throws Exception {
        String body = mockMvc.perform(get(CONTACT, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        Contracts.assertValid(Contracts.REST_ERROR, body);
    }

    @Test
    void 연락처_조회_외의_internal_요청은_토큰이_없으면_401() throws Exception {
        mockMvc.perform(get("/internal/v1/users/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/v1/users/1/contact/history")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/v1/other")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(CONTACT, 1)).andExpect(status().isUnauthorized());
    }
}
