package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.notification.application.SseEmitterRegistry;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/** SSE 구독 API (설계 문서 3-2의 2-3). */
@IntegrationTest
class NotificationSubscribeApiIntegrationTest {

    private static final String SUBSCRIBE = "/api/v1/notifications/subscribe";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    SseEmitterRegistry registry;

    TestUser user;

    @BeforeEach
    void setUp() throws Exception {
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
    }

    @Test
    void 구독하면_CONNECTED_이벤트와_SSE_응답_헤더를_보낸다() throws Exception {
        MvcResult result = subscribe();

        assertThat(result.getResponse().getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(result.getResponse().getHeader("X-Accel-Buffering")).isEqualTo("no");
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-cache");
        assertThat(result.getResponse().getContentAsString()).isEqualTo("event:CONNECTED\ndata: {}\n\n");
        assertThat(registry.connectionCount(user.id())).isEqualTo(1);
    }

    @Test
    void 여러_탭에서_연결하면_모든_연결에_이벤트를_보낸다() throws Exception {
        MvcResult first = subscribe();
        MvcResult second = subscribe();

        registry.send(user.id(), "REPORT_FAILED", "event-1", Map.of("sessionId", 1024));

        String expected = "id:event-1\nevent:REPORT_FAILED\ndata: {\"sessionId\":1024}\n\n";
        assertThat(first.getResponse().getContentAsString()).endsWith(expected);
        assertThat(second.getResponse().getContentAsString()).endsWith(expected);
    }

    @Test
    void 다른_사용자의_이벤트는_받지_않는다() throws Exception {
        MvcResult mine = subscribe();
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);

        registry.send(other.id(), "REPORT_FAILED", "event-1", Map.of("sessionId", 1024));

        assertThat(mine.getResponse().getContentAsString()).doesNotContain("REPORT_FAILED");
    }

    @Test
    void 하트비트는_주석_라인으로_보낸다() throws Exception {
        MvcResult result = subscribe();

        registry.sendHeartbeat();

        assertThat(result.getResponse().getContentAsString()).endsWith(":heartbeat\n\n");
    }

    @Test
    void 타임아웃되면_연결을_완료하고_연결_목록에서_뺀다() throws Exception {
        MvcResult result = subscribe();
        MockAsyncContext asyncContext = (MockAsyncContext) result.getRequest().getAsyncContext();

        // 서블릿 컨테이너의 비동기 타임아웃 알림. 서버가 연결을 완료(complete)하면 ASYNC 디스패치가 일어난다.
        for (AsyncListener listener : asyncContext.getListeners()) {
            listener.onTimeout(new AsyncEvent(asyncContext));
        }

        mockMvc.perform(asyncDispatch(result)).andExpect(status().isOk());
        assertThat(registry.connectionCount(user.id())).isZero();
    }

    @Test
    void 토큰_없이_구독하면_401() throws Exception {
        mockMvc.perform(get(SUBSCRIBE).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("X-Accel-Buffering"));
    }

    private MvcResult subscribe() throws Exception {
        return mockMvc.perform(get(SUBSCRIBE)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
    }
}
