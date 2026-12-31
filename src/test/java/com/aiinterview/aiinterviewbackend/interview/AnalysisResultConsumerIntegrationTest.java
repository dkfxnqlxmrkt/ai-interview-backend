package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.support.EventFlowPipelineTest;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.KafkaException;

/** 채점·리포트 결과 처리 실패의 재시도와 DLQ. 처리 실패는 정해 둔 면접의 점수를 저장할 때 오류를 내는 DB 트리거로 만든다. */
@EventFlowPipelineTest
@ExtendWith(OutputCaptureExtension.class)
class AnalysisResultConsumerIntegrationTest extends AnalysisFlowTestSupport {

    private static final String TOPIC = "scoring.finished";
    private static final String DLQ = "scoring.finished.dlq";
    /** 접속 불가(cannot_connect_now) */
    private static final String DB_DOWN = "57P03";
    /** 제약 위반. 기다려도 풀리지 않는다. */
    private static final String CONSTRAINT = "23514";

    @Autowired
    KafkaAckSender sender;

    @BeforeEach
    void installFailureTrigger() {
        jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS test_failing_session (session BIGINT PRIMARY KEY, state TEXT)");
        jdbcTemplate.execute("""
                CREATE OR REPLACE FUNCTION test_fail_scoring() RETURNS trigger AS $$
                DECLARE failure TEXT;
                BEGIN
                    SELECT state INTO failure FROM test_failing_session WHERE session = NEW.session_idx;
                    IF failure IS NOT NULL THEN
                        RAISE EXCEPTION 'simulated failure' USING ERRCODE = failure, DETAIL = NEW.ai_feedback;
                    END IF;
                    RETURN NEW;
                END $$ LANGUAGE plpgsql
                """);
        jdbcTemplate.execute("CREATE OR REPLACE TRIGGER test_fail_scoring BEFORE UPDATE OF score ON interview_qa_logs"
                + " FOR EACH ROW EXECUTE FUNCTION test_fail_scoring()");
        answer(1);
        finish();
    }

    @Test
    void 형식_오류는_재시도하지_않고_바로_DLQ로_보내고_다음_결과를_처리한다() {
        String valid = scoringCompleted(1, scoringRequestId(1), 80);
        String broken = valid.replace("\"score\":80.0", "\"score\":101");
        assertThat(broken).isNotEqualTo(valid);

        send(TOPIC, broken);
        send(TOPIC, valid);

        ConsumerRecord<String, String> dead = received(DLQ, sessionId, 1).getFirst();
        assertThat(dead.value()).isEqualTo(broken);
        assertDlqHeaders(dead, "INVALID_FORMAT", "0");
        eventually(() -> assertThat(score(1)).isEqualTo(80));
    }

    @Test
    void 다른_면접의_문항이면_형식_오류로_본다() {
        String message =
                scoringCompleted(1, scoringRequestId(1), 80).replace("\"qaLogId\":" + qaLogId(1), "\"qaLogId\":1");

        send(TOPIC, message);

        assertDlqHeaders(received(DLQ, sessionId, 1).getFirst(), "INVALID_FORMAT", "0");
    }

    @Test
    void 리포트_결과의_형식_오류도_그_토픽의_DLQ로_보낸다() {
        send("report.finished", reportCompleted(UUID.randomUUID()).replace("\"strengths\"", "\"strong\""));

        assertDlqHeaders(received("report.finished.dlq", sessionId, 1).getFirst(), "INVALID_FORMAT", "0");
    }

    @Test
    void 기다려도_풀리지_않는_오류는_세_번_재시도하고_DLQ로_보내며_피드백을_로그에_남기지_않는다(CapturedOutput output) {
        startFailing(CONSTRAINT);
        String message = scoringCompleted(1, scoringRequestId(1), 80);

        send(TOPIC, message);

        // 1·2·4초
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(output)
                        .containsPattern("Kafka message moved to DLQ.*key=" + sessionId + ".*reason=RETRY_EXHAUSTED"));
        ConsumerRecord<String, String> dead = received(DLQ, sessionId, 1).getFirst();
        assertThat(dead.value()).isEqualTo(message);
        assertDlqHeaders(dead, "RETRY_EXHAUSTED", "3");
        assertThat(score(1)).isNull();
        assertThat(output).contains("simulated failure").doesNotContain("피드백 1");
    }

    @Test
    void DB_접속_오류는_세_번보다_더_재시도해_DB가_살아나면_저장한다(CapturedOutput output) {
        startFailing(DB_DOWN);

        send(TOPIC, scoringCompleted(1, scoringRequestId(1), 80));
        eventually(() -> assertThat(output)
                .containsPattern("Analysis result processing failed.*key=" + sessionId + ".*attempt=6,"));
        stopFailing();

        eventually(() -> assertThat(score(1)).isEqualTo(80));
        assertThat(received(DLQ, sessionId, 0)).isEmpty();
    }

    @Test
    void DB_접속_오류도_제한_시간이_지나면_DLQ로_보내고_다음_결과를_처리한다() {
        startFailing(DB_DOWN);
        String message = scoringCompleted(1, scoringRequestId(1), 80);

        send(TOPIC, message);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(received(DLQ, sessionId, 1)).hasSize(1));
        ConsumerRecord<String, String> dead = received(DLQ, sessionId, 1).getFirst();
        assertThat(KafkaTestRecords.header(dead, "X-Dlq-Reason")).isEqualTo("RETRY_TIMEOUT");
        assertThat(Integer.parseInt(KafkaTestRecords.header(dead, "X-Retry-Count")))
                .isGreaterThan(3);
        // DLQ의 메시지를 원래 토픽에 다시 넣으면 처리된다.
        stopFailing();
        send(TOPIC, message);
        eventually(() -> assertThat(score(1)).isEqualTo(80));
    }

    @Test
    void DLQ_발행이_확인되기_전에는_offset을_커밋하지_않는다() throws Exception {
        String key = String.valueOf(sessionId);
        AtomicBoolean down = new AtomicBoolean(true);
        doAnswer(invocation -> {
                    if (down.get()) {
                        throw new KafkaException("simulated failure");
                    }
                    return invocation.callRealMethod();
                })
                .when(sender)
                .send(argThat(record -> record != null && key.equals(record.key())));

        RecordMetadata sent = kafkaTemplate.send(TOPIC, key, "not json").get().getRecordMetadata();
        verify(sender, timeout(10_000).atLeast(2)).send(argThat(record -> key.equals(record.key())));
        assertThat(committedOffset(sent)).isLessThanOrEqualTo(sent.offset());

        down.set(false);
        assertThat(received(DLQ, sessionId, 1)).hasSize(1);
        eventually(() -> assertThat(committedOffset(sent)).isGreaterThan(sent.offset()));
    }

    private void assertDlqHeaders(ConsumerRecord<String, String> record, String reason, String retryCount) {
        assertThat(KafkaTestRecords.header(record, "X-Dlq-Reason")).isEqualTo(reason);
        assertThat(KafkaTestRecords.header(record, "X-Retry-Count")).isEqualTo(retryCount);
        assertThat(record.headers().lastHeader("kafka_deliveryAttempt")).isNull();
    }

    private long committedOffset(RecordMetadata sent) throws Exception {
        try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
            OffsetAndMetadata committed = admin.listConsumerGroupOffsets("interview-scoring-result")
                    .partitionsToOffsetAndMetadata()
                    .get()
                    .get(new TopicPartition(TOPIC, sent.partition()));
            return committed == null ? 0 : committed.offset();
        }
    }

    private void startFailing(String sqlState) {
        jdbcTemplate.update("INSERT INTO test_failing_session VALUES (?, ?)", sessionId, sqlState);
    }

    private void stopFailing() {
        jdbcTemplate.update("DELETE FROM test_failing_session WHERE session = ?", sessionId);
    }
}
