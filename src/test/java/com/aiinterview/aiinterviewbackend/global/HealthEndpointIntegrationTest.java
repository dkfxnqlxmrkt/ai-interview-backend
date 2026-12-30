package com.aiinterview.aiinterviewbackend.global;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** 헬스 체크가 부가 기능의 외부 연결 상태로 DOWN이 되지 않는지 확인한다. k3s probe가 이 엔드포인트를 쓴다. */
@IntegrationTest
class HealthEndpointIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void 헬스_체크는_인증_없이_UP이다() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    /** k3s liveness·readiness probe가 쓰는 그룹 엔드포인트는 토큰 없이 열려 있다. */
    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health/liveness", "/actuator/health/readiness"})
    void probe_그룹은_인증_없이_UP이다(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
