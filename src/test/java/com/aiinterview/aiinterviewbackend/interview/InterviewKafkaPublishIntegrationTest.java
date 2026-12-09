package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.interview.application.InterviewTxService;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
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
 * <p>토픽은 모든 테스트가 공유하므로 메시지 키(이 테스트가 만든 {@code sessionId})로 걸러서 본다.
 */
@IntegrationTest
class InterviewKafkaPublishIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";
    private static final Duration RECEIVE_TIMEOUT = Duration.ofSeconds(10);
    /** 기대한 건수를 받은 뒤 더 오는 메시지가 없는지 확인하는 시간 */
    private static final Duration SETTLE_TIME = Duration.ofSeconds(1);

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

        ConsumerRecord<String, String> record = receive("answer.submitted", 1).getFirst();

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

        List<ConsumerRecord<String, String>> records = receive("answer.submitted", 1);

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
                receive("interview.completed", 1).getFirst();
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

        assertThat(receive("interview.completed", 0)).isEmpty();
    }

    @Test
    void 실패한_세션을_다시_종료하면_새_eventId로_재발행한다() throws Exception {
        submitAnswer("답변");
        finish();
        jdbcTemplate.update("UPDATE interview_sessions SET status = 'FAILED' WHERE idx = ?", sessionId);

        finish();

        List<ConsumerRecord<String, String>> records = receive("interview.completed", 2);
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

        assertThat(header(record, "X-Trace-Id")).isEqualTo(traceId);
        assertThat(header(record, "X-Event-Id")).isEqualTo(eventId);
        assertThat(header(record, "X-Retry-Count")).isEqualTo("0");
        assertThat(record.headers().lastHeader("__TypeId__")).isNull();
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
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

    /**
     * 토픽을 처음부터 읽어 이 세션의 메시지를 모은다. {@code expected}건을 받거나 시간이 다 되면 멈추고, 그 뒤 잠깐 더 읽어 초과 발행이 없는지도
     * 확인할 수 있게 한다.
     */
    private List<ConsumerRecord<String, String>> receive(String topic, int expected) {
        Map<String, Object> config = new HashMap<>(kafkaAdmin.getConfigurationProperties());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        String key = String.valueOf(sessionId);
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(info -> new TopicPartition(topic, info.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long receiveDeadline = System.nanoTime() + RECEIVE_TIMEOUT.toNanos();
            while (found.size() < expected && System.nanoTime() < receiveDeadline) {
                pollInto(consumer, key, found);
            }
            long settleDeadline = System.nanoTime() + SETTLE_TIME.toNanos();
            while (System.nanoTime() < settleDeadline) {
                pollInto(consumer, key, found);
            }
        }
        return found;
    }

    private static void pollInto(
            KafkaConsumer<String, String> consumer, String key, List<ConsumerRecord<String, String>> found) {
        for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
            if (key.equals(record.key())) {
                found.add(record);
            }
        }
    }
}
