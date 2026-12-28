package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.aiinterview.aiinterviewbackend.interview.application.AnalysisTimeoutService;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code ANALYZING}으로 10분이 지난 세션을 {@code FAILED}로 바꾸고 {@code report.generated}로 발행해 SSE {@code REPORT_FAILED}가 한 번 가는지 확인한다 (설계 문서 3-3의 4-4).
 *
 * <p>테스트에서는 스케줄링을 끄므로 서비스를 직접 호출한다. DB를 공유하므로 바뀐 건수가 아니라 이 테스트가 만든 세션의 상태로 확인한다.
 */
@IntegrationTest
class AnalysisTimeoutIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    AnalysisTimeoutService analysisTimeoutService;

    @Autowired
    KafkaAdmin kafkaAdmin;

    TestUser user;
    LocalDateTime now;

    @BeforeEach
    void setUp() throws Exception {
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        now = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Test
    void 분석_중으로_10분이_지난_세션은_FAILED로_바꾸고_report_generated를_한_번_발행해_REPORT_FAILED가_한_번_온다() throws Exception {
        long sessionId = insertSession("ANALYZING", now.minusMinutes(10).minusSeconds(1));
        MvcResult sse = subscribe();

        analysisTimeoutService.failTimedOutSessions(now);

        assertThat(status(sessionId)).isEqualTo("FAILED");
        List<ConsumerRecord<String, String>> records = receiveReportGenerated();
        assertThat(records).hasSize(1);
        String message = records.getFirst().value();
        Contracts.assertValid(Contracts.REPORT_GENERATED, message);
        JsonNode body = jsonMapper.readTree(message);
        assertThat(body.get("payload").get("sessionId").asLong()).isEqualTo(sessionId);
        assertThat(body.get("payload").get("userId").asLong()).isEqualTo(user.id());
        assertThat(body.get("payload").get("status").asString()).isEqualTo("FAILED");

        String expected = "id:" + body.get("eventId").asString() + "\nevent:REPORT_FAILED\ndata: {\"sessionId\":"
                + sessionId + "}\n\n";
        Awaitility.await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () -> assertThat(sse.getResponse().getContentAsString()).contains(expected));
        assertThat(sse.getResponse().getContentAsString()).containsOnlyOnce("event:REPORT_FAILED");
    }

    @Test
    void 아직_10분이_지나지_않은_세션은_그대로_둔다() {
        long sessionId = insertSession("ANALYZING", now.minusMinutes(9));

        analysisTimeoutService.failTimedOutSessions(now);

        assertThat(status(sessionId)).isEqualTo("ANALYZING");
    }

    @Test
    void 분석_중이_아닌_세션은_오래됐어도_바꾸지_않는다() {
        long inProgress = insertSession("IN_PROGRESS", now.minusHours(1));
        long completed = insertSession("COMPLETED", now.minusHours(1));
        long failed = insertSession("FAILED", now.minusHours(1));
        long noAnswer = insertSession("NO_ANSWER", now.minusHours(1));

        analysisTimeoutService.failTimedOutSessions(now);

        assertThat(status(inProgress)).isEqualTo("IN_PROGRESS");
        assertThat(status(completed)).isEqualTo("COMPLETED");
        assertThat(status(failed)).isEqualTo("FAILED");
        assertThat(status(noAnswer)).isEqualTo("NO_ANSWER");
    }

    @Test
    void 롤백되면_상태도_그대로이고_발행도_하지_않는다() throws Exception {
        long sessionId = insertSession("ANALYZING", now.minusMinutes(11));

        transactionTemplate.executeWithoutResult(tx -> {
            analysisTimeoutService.failTimedOutSessions(now);
            tx.setRollbackOnly();
        });

        assertThat(status(sessionId)).isEqualTo("ANALYZING");
        // 이어서 커밋한 건만 발행돼야 한다.
        analysisTimeoutService.failTimedOutSessions(now);
        assertThat(status(sessionId)).isEqualTo("FAILED");
        assertThat(receiveReportGenerated()).hasSize(1);
    }

    @Test
    void 재분석_요청이_행을_잠그고_종료_시각을_갱신하면_잠금이_풀린_뒤_조건을_다시_확인해_바꾸지_않는다() throws Exception {
        long sessionId = insertSession("ANALYZING", now.minusMinutes(11));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            // finish 재호출과 같은 순서: 세션 행을 잠그고 finished_at을 갱신한 뒤 커밋한다.
            Future<?> reanalysis = executor.submit(() -> transactionTemplate.executeWithoutResult(tx -> {
                jdbcTemplate.queryForObject(
                        "SELECT idx FROM interview_sessions WHERE idx = ? FOR UPDATE", Long.class, sessionId);
                jdbcTemplate.update(
                        "UPDATE interview_sessions SET finished_at = ? WHERE idx = ?",
                        Timestamp.valueOf(now),
                        sessionId);
                locked.countDown();
                awaitLatch(release);
            }));
            awaitLatch(locked);
            Future<Integer> timeout = executor.submit(() -> analysisTimeoutService.failTimedOutSessions(now));
            awaitBlockedOnRowLock();

            release.countDown();
            reanalysis.get(10, TimeUnit.SECONDS);
            timeout.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertThat(status(sessionId)).isEqualTo("ANALYZING");
    }

    /** 타임아웃 정리의 UPDATE가 행 잠금을 기다리기 시작할 때까지 기다린다. */
    private void awaitBlockedOnRowLock() {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .until(() -> jdbcTemplate.queryForObject("""
                                SELECT COUNT(*) FROM pg_stat_activity
                                 WHERE wait_event_type = 'Lock' AND query LIKE '%SET status = ''FAILED''%'
                                """, Integer.class) > 0);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** 이 테스트의 사용자(키 {@code userId})에게 발행된 {@code report.generated} */
    private List<ConsumerRecord<String, String>> receiveReportGenerated() {
        return KafkaTestRecords.receive(kafkaAdmin, "report.generated", String.valueOf(user.id()), 1);
    }

    private long insertSession(String status, LocalDateTime finishedAt) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO interview_sessions (user_idx, occupation, experience, status, finished_at)
                VALUES (?, 'ICT', 'EXPERIENCED', ?, ?) RETURNING idx
                """, Long.class, user.id(), status, Timestamp.valueOf(finishedAt));
    }

    private String status(long sessionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM interview_sessions WHERE idx = ?", String.class, sessionId);
    }

    private MvcResult subscribe() throws Exception {
        return mockMvc.perform(get("/api/v1/notifications/subscribe")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
    }
}
