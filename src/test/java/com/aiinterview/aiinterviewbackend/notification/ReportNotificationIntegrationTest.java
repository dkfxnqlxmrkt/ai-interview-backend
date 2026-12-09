package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.ReportGeneratedMessages;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI Worker가 발행한 {@code report.generated}를 받아 SSE {@code REPORT_READY}·{@code REPORT_FAILED}를 보내는지, 같은 {@code eventId}를
 * 두 번 받아도 한 번만 알리는지 확인한다 (설계 문서 3-2의 2-3, 3-3의 5장).
 */
@IntegrationTest
class ReportNotificationIntegrationTest {

    private static final Duration RECEIVE_TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    TestUser user;
    long sessionId;
    MvcResult sse;

    @BeforeEach
    void setUp() throws Exception {
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        sessionId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        sse = mockMvc.perform(get("/api/v1/notifications/subscribe")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    @Test
    void 리포트가_완료되면_REPORT_READY를_보낸다() throws Exception {
        String eventId = UUID.randomUUID().toString();

        send(eventId, ReportGeneratedMessages.completed(jsonMapper, eventId, user.id(), sessionId, 305));

        awaitSse("id:" + eventId + "\nevent:REPORT_READY\ndata: {\"sessionId\":" + sessionId
                + ",\"reportId\":305,\"totalScore\":87.5}\n\n");
    }

    @Test
    void 리포트_생성이_실패하면_REPORT_FAILED를_보낸다() throws Exception {
        String eventId = UUID.randomUUID().toString();

        send(eventId, ReportGeneratedMessages.failed(jsonMapper, eventId, user.id(), sessionId));

        awaitSse("id:" + eventId + "\nevent:REPORT_FAILED\ndata: {\"sessionId\":" + sessionId + "}\n\n");
    }

    @Test
    void 같은_eventId를_두_번_받아도_한_번만_알린다() throws Exception {
        String duplicated = UUID.randomUUID().toString();
        String message = ReportGeneratedMessages.completed(jsonMapper, duplicated, user.id(), sessionId, 305);
        String next = UUID.randomUUID().toString();

        send(duplicated, message);
        send(duplicated, message);
        // 키(userId)가 같아 같은 파티션에 순서대로 들어간다. 이 이벤트가 오면 앞의 중복 메시지도 처리가 끝난 것이다.
        send(next, ReportGeneratedMessages.failed(jsonMapper, next, user.id(), sessionId));

        awaitSse("id:" + next + "\n");
        String content = sse.getResponse().getContentAsString();
        assertThat(content.split("id:" + duplicated + "\n", -1)).hasSize(2);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM processed_events WHERE event_id = ?::uuid AND consumer_group = ?",
                        Integer.class,
                        duplicated,
                        "notification-sender"))
                .isEqualTo(1);
    }

    private void send(String eventId, String message) throws Exception {
        ReportGeneratedMessages.send(kafkaTemplate, user.id(), eventId, message);
    }

    private void awaitSse(String expected) {
        await().atMost(RECEIVE_TIMEOUT)
                .untilAsserted(
                        () -> assertThat(sse.getResponse().getContentAsString()).contains(expected));
    }
}
