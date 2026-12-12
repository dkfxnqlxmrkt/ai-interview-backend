package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewTxService;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 면접 도메인 이벤트가 커밋 후에만 Kafka로 발행되고, 메시지의 키·헤더·JSON 본문이 설계 문서 3-3의 2장과 같은지 확인한다.
 *
 * <p>본문은 레포 간 계약 {@code contracts/events/*.schema.json}으로도 검증한다. 토픽은 모든 테스트가 공유하므로 메시지 키(이 테스트가 만든 {@code sessionId})로 걸러서 본다.
 */
@IntegrationTest
class InterviewKafkaPublishIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    InterviewTxService txService;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    KafkaAdmin kafkaAdmin;

    TestUser user;
    long sessionId;
    long qaLogId;
    String traceId;

    @BeforeEach
    void setUp() throws Exception {
        WireMockConfiguration.server().resetAll();
        WireMockConfiguration.server()
                .stubFor(WireMock.post("/ai/v1/questions/first")
                        .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"첫 질문입니다.\"}")));
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        String response = mockMvc.perform(post(SESSIONS)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("occupation", "ICT", "experience", "EXPERIENCED"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        sessionId = jsonMapper.readTree(response).get("sessionId").asLong();
        qaLogId = jsonMapper.readTree(response).get("question").get("qaLogId").asLong();
        traceId = "kafka-" + UUID.randomUUID().toString().substring(0, 8);
    }

    // ---------- answer.submitted ----------

    @Test
    void 답변을_제출하면_answer_submitted를_설계_문서_형식으로_발행한다() throws Exception {
        submitAnswer("메시지 큐 병목을 해결했습니다.");

        ConsumerRecord<String, String> record =
                receive(KafkaTopics.ANSWER_SUBMITTED, 1).getFirst();

        JsonNode body = jsonMapper.readTree(record.value());
        assertEnvelope(record, body, "ANSWER_SUBMITTED");
        JsonNode payload = body.get("payload");
        assertThat(payload.propertyNames())
                .containsExactlyInAnyOrder(
                        "sessionId",
                        "userId",
                        "qaLogId",
                        "step",
                        "occupation",
                        "experience",
                        "questionText",
                        "answerText");
        assertThat(payload.get("sessionId").asLong()).isEqualTo(sessionId);
        assertThat(payload.get("userId").asLong()).isEqualTo(user.id());
        assertThat(payload.get("qaLogId").asLong()).isEqualTo(qaLogId);
        assertThat(payload.get("step").asInt()).isEqualTo(1);
        assertThat(payload.get("occupation").asString()).isEqualTo("ICT");
        assertThat(payload.get("experience").asString()).isEqualTo("EXPERIENCED");
        assertThat(payload.get("questionText").asString()).isEqualTo("첫 질문입니다.");
        assertThat(payload.get("answerText").asString()).isEqualTo("메시지 큐 병목을 해결했습니다.");
    }

    @Test
    void 답변_저장이_롤백되면_발행하지_않는다() {
        transactionTemplate.executeWithoutResult(tx -> {
            txService.submitAnswer(user.id(), sessionId, qaLogId, "롤백된 답변", 30);
            tx.setRollbackOnly();
        });
        // 롤백한 답변은 저장되지 않았으므로 같은 문항에 다시 제출할 수 있다. 이 커밋 건만 발행돼야 한다.
        txService.submitAnswer(user.id(), sessionId, qaLogId, "커밋된 답변", 30);

        List<ConsumerRecord<String, String>> records = receive(KafkaTopics.ANSWER_SUBMITTED, 1);

        assertThat(records)
                .singleElement()
                .satisfies(record -> assertThat(jsonMapper
                                .readTree(record.value())
                                .get("payload")
                                .get("answerText")
                                .asString())
                        .isEqualTo("커밋된 답변"));
    }

    // ---------- interview.completed ----------

    @Test
    void 면접을_종료하면_interview_completed를_설계_문서_형식으로_발행한다() throws Exception {
        submitAnswer("답변");

        finish();

        ConsumerRecord<String, String> record =
                receive(KafkaTopics.INTERVIEW_COMPLETED, 1).getFirst();
        JsonNode body = jsonMapper.readTree(record.value());
        assertEnvelope(record, body, "INTERVIEW_COMPLETED");
        JsonNode payload = body.get("payload");
        assertThat(payload.propertyNames())
                .containsExactlyInAnyOrder("sessionId", "userId", "occupation", "experience", "totalQuestions");
        assertThat(payload.get("sessionId").asLong()).isEqualTo(sessionId);
        assertThat(payload.get("userId").asLong()).isEqualTo(user.id());
        assertThat(payload.get("occupation").asString()).isEqualTo("ICT");
        assertThat(payload.get("experience").asString()).isEqualTo("EXPERIENCED");
        assertThat(payload.get("totalQuestions").asInt()).isEqualTo(1);
    }

    @Test
    void 면접_종료가_롤백되면_발행하지_않는다() {
        txService.submitAnswer(user.id(), sessionId, qaLogId, "답변", 30);
        transactionTemplate.executeWithoutResult(tx -> {
            txService.finish(user.id(), sessionId, Duration.ofMinutes(1));
            tx.setRollbackOnly();
        });

        assertThat(receive(KafkaTopics.INTERVIEW_COMPLETED, 0)).isEmpty();
    }

    @Test
    void 실패한_세션을_다시_종료하면_새_eventId로_재발행한다() throws Exception {
        submitAnswer("답변");
        finish();
        jdbcTemplate.update("UPDATE interview_sessions SET status = 'FAILED' WHERE idx = ?", sessionId);

        finish();

        List<ConsumerRecord<String, String>> records = receive(KafkaTopics.INTERVIEW_COMPLETED, 2);
        assertThat(records).hasSize(2);
        List<String> eventIds = records.stream()
                .map(record ->
                        jsonMapper.readTree(record.value()).get("eventId").asString())
                .toList();
        assertThat(eventIds).doesNotHaveDuplicates();
    }

    // ---------- helpers ----------

    /** 공통 본문 필드와 헤더가 설계 문서 3-3의 2장과 같은지 확인한다. */
    private void assertEnvelope(ConsumerRecord<String, String> record, JsonNode body, String eventType) {
        // 레포 간 계약(JSON Schema). worker가 같은 스키마로 소비 쪽을 검증한다.
        Contracts.assertValid(
                eventType.equals("ANSWER_SUBMITTED") ? Contracts.ANSWER_SUBMITTED : Contracts.INTERVIEW_COMPLETED,
                record.value());
        assertThat(record.key()).isEqualTo(String.valueOf(sessionId));
        assertThat(body.propertyNames())
                .containsExactlyInAnyOrder("eventId", "traceId", "eventType", "occurredAt", "payload");
        assertThat(body.get("eventType").asString()).isEqualTo(eventType);
        assertThat(body.get("traceId").asString()).isEqualTo(traceId);
        String eventId = body.get("eventId").asString();
        assertThat(UUID.fromString(eventId)).isNotNull();
        String occurredAt = body.get("occurredAt").asString();
        assertThat(occurredAt).endsWith("+09:00");
        assertThat(OffsetDateTime.parse(occurredAt)).isNotNull();

        assertThat(KafkaTestRecords.header(record, "X-Trace-Id")).isEqualTo(traceId);
        assertThat(KafkaTestRecords.header(record, "X-Event-Id")).isEqualTo(eventId);
        assertThat(KafkaTestRecords.header(record, "X-Retry-Count")).isEqualTo("0");
        assertThat(record.headers().lastHeader("__TypeId__")).isNull();
    }

    private void submitAnswer(String answerText) throws Exception {
        mockMvc.perform(post(SESSIONS + "/{sessionId}/answers", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .header("X-Trace-Id", traceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("qaLogId", qaLogId, "answerText", answerText, "answerTimeSec", 30))))
                .andExpect(status().isAccepted());
    }

    private void finish() throws Exception {
        mockMvc.perform(post(SESSIONS + "/{sessionId}/finish", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .header("X-Trace-Id", traceId))
                .andExpect(status().isAccepted());
    }

    private List<ConsumerRecord<String, String>> receive(String topic, int expected) {
        return KafkaTestRecords.receive(kafkaAdmin, topic, String.valueOf(sessionId), expected);
    }
}
