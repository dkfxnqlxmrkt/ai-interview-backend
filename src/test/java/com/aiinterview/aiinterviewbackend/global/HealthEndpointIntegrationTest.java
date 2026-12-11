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

/**
 * 헬스 체크가 부가 기능의 외부 연결 상태로 DOWN이 되지 않는지 확인한다. k3s readiness가 이 엔드포인트를 쓴다.
 *
 * <p>메일 의존성을 넣으면 Boot가 SMTP 헬스 체크를 켜는데, 이메일을 쓰지 않는 환경에서는 연결에 실패해 503이 됐다.
 */
@IntegrationTest
class HealthEndpointIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void 이메일을_쓰지_않아도_헬스_체크는_UP이다() throws Exception {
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
