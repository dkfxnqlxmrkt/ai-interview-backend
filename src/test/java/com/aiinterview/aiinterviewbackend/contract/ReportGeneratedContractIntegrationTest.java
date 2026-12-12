package com.aiinterview.aiinterviewbackend.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.ReportGeneratedMessages;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 계약 예시 {@code events/examples/report.generated--*.json}을 {@code ReportGeneratedConsumer}가 처리하고, 그 결과 보내는 SSE 데이터가
 * SSE 계약({@code rest/notifications/sse-*.data.schema.json})에 맞는지 확인한다.
 *
 * <p>공유 토픽·DB이므로 예시의 {@code eventId}·{@code userId}·{@code sessionId}만 이 테스트 값으로 바꾸고 나머지는 그대로 보낸다.
 */
@IntegrationTest
class ReportGeneratedContractIntegrationTest {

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

    @ParameterizedTest
    @CsvSource({
        "events/examples/report.generated--completed.json, REPORT_READY, rest/notifications/sse-report-ready.data.schema.json",
        "events/examples/report.generated--failed.json, REPORT_FAILED, rest/notifications/sse-report-failed.data.schema.json"
    })
    void 계약_예시를_처리해_SSE_계약에_맞는_알림을_보낸다(String examplePath, String sseEvent, String sseSchema) throws Exception {
        String eventId = UUID.randomUUID().toString();
        ObjectNode message = (ObjectNode) jsonMapper.readTree(Contracts.read(examplePath));
        message.put("eventId", eventId);
        ObjectNode payload = (ObjectNode) message.get("payload");
        payload.put("userId", user.id());
        payload.put("sessionId", sessionId);
        String value = message.toString();
        Contracts.assertValid(Contracts.REPORT_GENERATED, value);

        ReportGeneratedMessages.send(kafkaTemplate, user.id(), eventId, value);

        String data = awaitSseData(eventId, sseEvent);
        Contracts.assertValid(sseSchema, data);
        assertThat(jsonMapper.readTree(data).get("sessionId").asLong()).isEqualTo(sessionId);
        Contracts.assertValid(Contracts.SSE_CONNECTED, sseData("CONNECTED"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM processed_events WHERE event_id = ?::uuid AND consumer_group = ?",
                        Integer.class,
                        eventId,
                        "notification-sender"))
                .isEqualTo(1);
    }

    private String awaitSseData(String eventId, String eventName) {
        Pattern pattern =
                Pattern.compile("id:" + Pattern.quote(eventId) + "\nevent:" + eventName + "\ndata:\\s?([^\n]*)\n");
        String[] data = new String[1];
        await().atMost(RECEIVE_TIMEOUT).untilAsserted(() -> {
            Matcher matcher = pattern.matcher(sse.getResponse().getContentAsString());
            assertThat(matcher.find()).isTrue();
            data[0] = matcher.group(1);
        });
        return data[0];
    }

    private String sseData(String eventName) throws Exception {
        Matcher matcher = Pattern.compile("event:" + eventName + "\ndata:\\s?([^\n]*)\n")
                .matcher(sse.getResponse().getContentAsString());
        assertThat(matcher.find()).as("SSE %s 이벤트", eventName).isTrue();
        return matcher.group(1);
    }
}
