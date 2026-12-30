package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.support.AccountStub;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.aiinterview.aiinterviewbackend.support.WithdrawalPipelineTest;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code user.withdrawn} 처리와 실패 처리 (설계 문서 3-3의 2-4, 3장). 처리 실패는 DB 트리거로 만든다. 정해 둔 회원 번호를 {@code
 * withdrawn_users}에 넣으면 오류가 난다.
 */
@WithdrawalPipelineTest
@ExtendWith(OutputCaptureExtension.class)
class UserWithdrawnConsumerIntegrationTest {

    private static final String TOPIC = "user.withdrawn";
    private static final String RETRY = "user.withdrawn.retry";
    private static final String DLQ = "user.withdrawn.dlq";
    /** 다음 메시지가 앞 메시지를 기다리는지 보려고 모두 같은 파티션에 넣는다. */
    private static final int PARTITION = 0;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Autowired
    KafkaAckSender sender;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    MockMvc mockMvc;

    /** 앱이 먼저 뜨고 계정 서비스가 나중에 토픽을 만드는 순서다. 아래 테스트는 모두 이렇게 늦게 생긴 토픽에서 소식을 받는다. */
    @BeforeAll
    static void createTopicAfterStartup(
            @Autowired KafkaAdmin kafkaAdmin, @Autowired KafkaListenerEndpointRegistry listeners) throws Exception {
        try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
            assertThat(listeners.getListenerContainer("interview-withdrawal").isRunning())
                    .isTrue();
            assertThat(admin.listTopics().names().get()).doesNotContain(TOPIC);
        }
        kafkaAdmin.createOrModifyTopics(
                TopicBuilder.name(TOPIC).partitions(3).replicas(1).build());
    }

    @BeforeEach
    void installFailureTrigger() {
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS test_failing (member BIGINT PRIMARY KEY)");
        jdbcTemplate.execute("""
                CREATE OR REPLACE FUNCTION test_fail_withdrawal() RETURNS trigger AS $$
                BEGIN
                    IF EXISTS (SELECT 1 FROM test_failing WHERE member = NEW.user_idx) THEN
                        RAISE EXCEPTION 'simulated failure';
                    END IF;
                    RETURN NEW;
                END $$ LANGUAGE plpgsql
                """);
        jdbcTemplate.execute("CREATE OR REPLACE TRIGGER test_fail_withdrawal BEFORE INSERT ON withdrawn_users"
                + " FOR EACH ROW EXECUTE FUNCTION test_fail_withdrawal()");
    }

    @Test
    void 앱보다_늦게_생긴_토픽의_소식을_받아_그_회원의_기록만_지우고_남은_토큰으로_면접을_시작하지_못하게_한다() throws Exception {
        long userId = userWithInterview();
        long other = userWithInterview();
        long sessionId = jdbcTemplate.queryForObject(
                "SELECT idx FROM interview_sessions WHERE user_idx = ?", Long.class, userId);
        jdbcTemplate.update(
                "INSERT INTO interview_qa_logs (session_idx, step, question_type, question_text) VALUES (?, 1, 'MAIN', '질문')",
                sessionId);
        jdbcTemplate.update("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, 80, '{"expertise": 80, "logic": 80, "communication": 80, "attitude": 80}', '총평', '[]', '[]')
                """, sessionId);

        send(TOPIC, userId, message(userId));
        awaitDeleted(userId);

        assertThat(interviews(other)).isEqualTo(1);
        for (String table : List.of("interview_qa_logs", "interview_reports")) {
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM " + table + " WHERE session_idx = ?", Integer.class, sessionId))
                    .as(table)
                    .isZero();
        }
        String authorization = "Bearer " + AccountStub.token(userId);
        WireMockConfiguration.server().resetAll();
        WireMockConfiguration.server()
                .stubFor(WireMock.post("/ai/v1/questions/first")
                        .willReturn(
                                WireMock.okJson(Contracts.read("ai-worker/examples/questions-first.response.json"))));
        mockMvc.perform(post("/api/v1/interviews/sessions")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"occupation\": \"ICT\", \"experience\": \"NEW\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/interviews/sessions/{sessionId}", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        assertThat(interviews(userId)).isZero();
    }

    @Test
    void 같은_소식을_두_번_받아도_결과가_같다() throws Exception {
        long userId = userWithInterview();
        long other = userWithInterview();
        long next = userWithInterview();
        String message = message(userId);

        send(TOPIC, userId, message);
        send(TOPIC, userId, message);
        send(TOPIC, next, message(next));
        awaitDeleted(next);

        assertDeleted(userId);
        assertThat(interviews(other)).isEqualTo(1);
        assertThat(withdrawnCount(other)).isZero();
        assertThat(KafkaTestRecords.receive(kafkaAdmin, RETRY, key(userId), 0)).isEmpty();
        assertThat(KafkaTestRecords.receive(kafkaAdmin, DLQ, key(userId), 0)).isEmpty();
    }

    @Test
    void 처리에_실패하면_재시도_토픽으로_옮기고_복구되면_처리하며_기본_토픽의_다음_소식은_기다리지_않는다(CapturedOutput output) throws Exception {
        long failing = userWithInterview();
        long next = userWithInterview();
        startFailing(failing);
        Instant before = Instant.now();
        String message = message(failing);

        send(TOPIC, failing, message);
        send(TOPIC, next, message(next));
        awaitDeleted(next);

        // 실패는 롤백돼 아무것도 남지 않고, 재시도가 이어진다.
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(
                        () -> assertThat(output).contains("Withdrawal retry failed. key=" + failing, "attempt=2,"));
        assertThat(interviews(failing)).isEqualTo(1);
        assertThat(withdrawnCount(failing)).isZero();
        List<ConsumerRecord<String, String>> moved = KafkaTestRecords.receive(kafkaAdmin, RETRY, key(failing), 1);
        assertThat(moved).singleElement().satisfies(record -> {
            assertThat(record.partition()).isEqualTo(PARTITION);
            assertThat(record.value()).isEqualTo(message);
            assertThat(KafkaTestRecords.header(record, "X-Trace-Id")).isEqualTo("trace-" + failing);
            assertThat(KafkaTestRecords.header(record, "X-Retry-Count")).isEqualTo("0");
            assertThat(Instant.parse(KafkaTestRecords.header(record, "X-First-Failed-At")))
                    .isBetween(before, Instant.now());
        });

        stopFailing(failing);
        awaitDeleted(failing);
        assertThat(KafkaTestRecords.receive(kafkaAdmin, DLQ, key(failing), 0)).isEmpty();
    }

    @Test
    void 처음_실패한_때부터_24시간이_지나면_이유와_함께_DLQ로_보내고_다음_소식을_처리한다(CapturedOutput output) throws Exception {
        long expired = userWithInterview();
        long expiring = userWithInterview();
        long next = userWithInterview();
        startFailing(expired);
        startFailing(expiring);

        // 다른 Pod가 재시도하던 소식을 이어받은 것과 같다. 제한 시간은 헤더의 시각부터 센다.
        send(RETRY, expired, message(expired), Instant.now().minus(Duration.ofHours(25)));
        send(
                RETRY,
                expiring,
                message(expiring),
                Instant.now().minus(Duration.ofHours(24)).plusSeconds(3));
        send(RETRY, next, message(next), Instant.now());

        ConsumerRecord<String, String> dead = receiveOne(DLQ, expired);
        assertDlqHeaders(dead, "RETRY_TIMEOUT", "1");
        assertThat(KafkaTestRecords.header(dead, "X-Dlq-Exception")).startsWith("org.springframework.");
        assertThat(dead.partition()).isEqualTo(PARTITION);
        assertThat(dead.headers().lastHeader("kafka_deliveryAttempt")).isNull();
        assertThat(Integer.parseInt(KafkaTestRecords.header(receiveOne(DLQ, expiring), "X-Retry-Count")))
                .isGreaterThan(1);
        awaitDeleted(next);
        assertThat(output)
                .containsPattern("ERROR.*trace-" + expired + ".*Kafka message moved to DLQ.*key=" + expired
                        + ".*reason=RETRY_TIMEOUT");
    }

    @Test
    void 시간이_지난_소식도_한_번은_시도한다() throws Exception {
        long userId = userWithInterview();

        send(RETRY, userId, message(userId), Instant.now().minus(Duration.ofDays(3)));

        awaitDeleted(userId);
        assertThat(KafkaTestRecords.receive(kafkaAdmin, DLQ, key(userId), 0)).isEmpty();
    }

    @Test
    void 값이_없는_헤더가_있어도_처리한다() throws Exception {
        long userId = userWithInterview();
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, PARTITION, key(userId), message(userId));
        record.headers().add("X-Trace-Id", null);

        kafkaTemplate.send(record).get();

        awaitDeleted(userId);
    }

    @ParameterizedTest
    @ValueSource(strings = {TOPIC, RETRY})
    void 형식_오류는_재시도하지_않고_DLQ로_보낸다(String topic) throws Exception {
        long userId = userWithInterview();
        long next = userWithInterview();
        String broken = message(userId).replace("\"userId\"", "\"memberId\"");

        send(topic, userId, broken);
        send(topic, next, message(next));

        ConsumerRecord<String, String> dead = receiveOne(DLQ, userId);
        assertThat(dead.value()).isEqualTo(broken);
        assertDlqHeaders(dead, "INVALID_FORMAT", topic.equals(TOPIC) ? "0" : "1");
        assertThat(KafkaTestRecords.header(dead, "X-Dlq-Exception")).endsWith(".InvalidEventException");
        awaitDeleted(next);
        assertThat(interviews(userId)).isEqualTo(1);
        assertThat(KafkaTestRecords.receive(kafkaAdmin, RETRY, key(userId), 0)).hasSize(topic.equals(RETRY) ? 1 : 0);
    }

    @Test
    void 다음_토픽으로_옮기지_못하면_offset을_커밋하지_않고_다시_시도한다() throws Exception {
        long userId = userWithInterview();
        String broken = message(userId).replace("USER_WITHDRAWN", "OTHER");
        AtomicBoolean down = new AtomicBoolean(true);
        doAnswer(invocation -> {
                    if (down.get()) {
                        throw new KafkaException("simulated failure");
                    }
                    return invocation.callRealMethod();
                })
                .when(sender)
                .send(argThat(record -> record != null && key(userId).equals(record.key())));

        RecordMetadata sent = send(TOPIC, userId, broken);
        verify(sender, timeout(10_000).atLeast(2))
                .send(argThat(record -> key(userId).equals(record.key())));
        assertThat(committedOffset("interview-withdrawal")).isLessThanOrEqualTo(sent.offset());

        down.set(false);
        receiveOne(DLQ, userId);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() ->
                        assertThat(committedOffset("interview-withdrawal")).isGreaterThan(sent.offset()));
    }

    private void assertDlqHeaders(ConsumerRecord<String, String> record, String reason, String retryCount) {
        assertThat(KafkaTestRecords.header(record, "X-Dlq-Reason")).isEqualTo(reason);
        assertThat(KafkaTestRecords.header(record, "X-Retry-Count")).isEqualTo(retryCount);
        assertThat(KafkaTestRecords.header(record, "X-Trace-Id")).isEqualTo("trace-" + record.key());
        assertThat(KafkaTestRecords.header(record, "X-Event-Id")).isNotNull();
    }

    /** 회원 테이블에 없는 번호를 쓴다. 면접 쪽은 회원 테이블을 보지 않는다. */
    private long userWithInterview() {
        long userId = 1_000_000_000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000_000L);
        jdbcTemplate.update(
                "INSERT INTO interview_sessions (user_idx, occupation, experience) VALUES (?, 'ICT', 'NEW')", userId);
        return userId;
    }

    private static String message(long userId) {
        return Contracts.read("events/examples/user.withdrawn.json")
                .replace(
                        "880e8400-e29b-41d4-a716-446655440003",
                        UUID.randomUUID().toString())
                .replace("9f8e7d6c5b4a3210", "trace-" + userId)
                .replace("42\n", userId + "\n");
    }

    private RecordMetadata send(String topic, long userId, String message) throws Exception {
        return send(topic, userId, message, null);
    }

    private RecordMetadata send(String topic, long userId, String message, Instant firstFailedAt) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, PARTITION, key(userId), message);
        addHeader(record, "X-Trace-Id", "trace-" + userId);
        addHeader(record, "X-Event-Id", UUID.randomUUID().toString());
        addHeader(record, "X-Retry-Count", "0");
        if (firstFailedAt != null) {
            addHeader(record, "X-First-Failed-At", firstFailedAt.toString());
        }
        return kafkaTemplate.send(record).get().getRecordMetadata();
    }

    private static void addHeader(ProducerRecord<String, String> record, String name, String value) {
        record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
    }

    private ConsumerRecord<String, String> receiveOne(String topic, long userId) {
        List<ConsumerRecord<String, String>> records = KafkaTestRecords.receive(kafkaAdmin, topic, key(userId), 1);
        assertThat(records).hasSize(1);
        return records.getFirst();
    }

    private long committedOffset(String group) throws Exception {
        try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
            OffsetAndMetadata committed = admin.listConsumerGroupOffsets(group)
                    .partitionsToOffsetAndMetadata()
                    .get()
                    .get(new TopicPartition(TOPIC, PARTITION));
            return committed == null ? 0 : committed.offset();
        }
    }

    private void startFailing(long userId) {
        jdbcTemplate.update("INSERT INTO test_failing VALUES (?)", userId);
    }

    private void stopFailing(long userId) {
        jdbcTemplate.update("DELETE FROM test_failing WHERE member = ?", userId);
    }

    private void awaitDeleted(long userId) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertDeleted(userId));
    }

    private void assertDeleted(long userId) {
        assertThat(withdrawnCount(userId)).isEqualTo(1);
        assertThat(interviews(userId)).isZero();
    }

    private int interviews(long userId) {
        return count("interview_sessions", userId);
    }

    private int withdrawnCount(long userId) {
        return count("withdrawn_users", userId);
    }

    private int count(String table, long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE user_idx = ?", Integer.class, userId);
    }

    private static String key(long userId) {
        return String.valueOf(userId);
    }
}
