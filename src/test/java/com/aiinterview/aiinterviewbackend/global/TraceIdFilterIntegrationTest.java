package com.aiinterview.aiinterviewbackend.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class TraceIdFilterIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void 요청에_traceId가_없으면_16자리를_생성해_응답_헤더와_에러_본문에_넣는다() throws Exception {
        String traceId = mockMvc.perform(get("/api/v1/users/me"))
                .andReturn()
                .getResponse()
                .getHeader("X-Trace-Id");

        assertThat(traceId).matches("^[0-9a-f]{16}$");
        mockMvc.perform(get("/api/v1/users/me").header("X-Trace-Id", traceId))
                .andExpect(jsonPath("$.traceId").value(traceId));
    }

    @Test
    void 요청의_traceId를_이어받는다() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header("X-Trace-Id", "9f8e7d6c5b4a3210"))
                .andExpect(header().string("X-Trace-Id", "9f8e7d6c5b4a3210"))
                .andExpect(jsonPath("$.traceId").value("9f8e7d6c5b4a3210"));
    }

    @Test
    void 형식이_잘못된_traceId는_새로_생성한다() throws Exception {
        String traceId = mockMvc.perform(get("/api/v1/users/me").header("X-Trace-Id", "bad\nvalue"))
                .andReturn()
                .getResponse()
                .getHeader("X-Trace-Id");

        assertThat(traceId).matches("^[0-9a-f]{16}$");
    }
}
