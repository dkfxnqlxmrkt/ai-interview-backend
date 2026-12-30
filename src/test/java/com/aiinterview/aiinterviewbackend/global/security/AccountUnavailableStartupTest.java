package com.aiinterview.aiinterviewbackend.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.TestcontainersConfiguration;
import com.aiinterview.aiinterviewbackend.support.AccountStub;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 계정 서비스가 꺼져 있어도 앱이 뜨고, 공개키를 받지 못하면 화면이 로그아웃하지 않게 401 대신 500으로 답하는지 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, WireMockConfiguration.class})
@TestPropertySource(properties = "ACCOUNT_BASE_URL=http://localhost:1")
class AccountUnavailableStartupTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void 헬스_체크는_UP이고_토큰은_확인하지_못해_공통_형식의_500이다() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());

        String body = mockMvc.perform(get("/api/v1/interviews/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + AccountStub.token(42))
                        .header("X-Trace-Id", "account-down-1"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string("X-Trace-Id", "account-down-1"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        Contracts.assertValid(Contracts.REST_ERROR, body);
        assertThat(body).contains("\"code\":\"INTERNAL_ERROR\"", "account-down-1");
    }
}
