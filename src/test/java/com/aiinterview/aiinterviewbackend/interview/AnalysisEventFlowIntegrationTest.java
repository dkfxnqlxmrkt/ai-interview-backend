package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.aiinterview.aiinterviewbackend.interview.application.AnalysisResultService;
import com.aiinterview.aiinterviewbackend.interview.application.AnalysisTimeoutService;
import com.aiinterview.aiinterviewbackend.interview.application.ReportResult;
import com.aiinterview.aiinterviewbackend.interview.application.ScoringResult;
import com.aiinterview.aiinterviewbackend.interview.application.WithdrawnUserService;
import com.aiinterview.aiinterviewbackend.interview.domain.CategoryScores;
import com.aiinterview.aiinterviewbackend.support.EventFlowPipelineTest;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;

/** 새 이벤트 흐름(설계 문서 3-3의 7장)을 켠 상태의 채점·리포트 요청과 결과 처리. */
@EventFlowPipelineTest
@ExtendWith(OutputCaptureExtension.class)
class AnalysisEventFlowIntegrationTest extends AnalysisFlowTestSupport {

    @Autowired
    AnalysisResultService resultService;

    @Autowired
    AnalysisTimeoutService timeoutService;

    @Autowired
    WithdrawnUserService withdrawnUserService;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    KafkaContainer kafka;

    // ---------- 처음부터 끝까지 ----------

    @Test
    void 채점_요청부터_리포트_알림까지_Kafka로_이어지고_옛_이벤트는_나가지_않는다() {
        answer(1);
        assertThat(pendingScoringRequests()).as("다음 질문이 나오기 전").isEmpty();
        nextQuestion(2);

        eventOutbox.publishPending();
        ConsumerRecord<String, String> first =
                received("scoring.requested", sessionId, 1).getFirst();
        JsonNode firstPayload = jsonMapper.readTree(first.value()).get("payload");
        assertThat(firstPayload.get("qaLogId").asLong()).isEqualTo(qaLogId(1));
        assertThat(firstPayload.get("questionText").asString()).isEqualTo("질문 1");
        assertThat(firstPayload.get("answerText").asString()).isEqualTo("답변 1");
        assertThat(firstPayload.get("knowledgeId").asLong()).isEqualTo(381);
        assertThat(KafkaTestRecords.header(first, "X-Event-Id"))
                .isEqualTo(scoringRequestId(1).toString());
        assertThat(KafkaTestRecords.header(first, "X-Retry-Count")).isEqualTo("0");
        assertThat(KafkaTestRecords.header(first, "X-Trace-Id"))
                .isEqualTo(jsonMapper.readTree(first.value()).get("traceId").asString());
        send("scoring.finished", scoringCompleted(1, scoringRequestId(1), 80.5));
        eventually(() -> assertThat(score(1)).isEqualTo(80.5));

        answer(2);
        finish();
        assertThat(pendingScoringRequests()).singleElement().satisfies(request -> {
            assertThat(requestedQaLog(request)).isEqualTo(qaLogId(2));
            assertThat(request.get("payload").get("knowledgeId").isNull()).isTrue();
        });
        send("scoring.finished", scoringCompleted(2, scoringRequestId(2), 70));
        eventually(() -> assertThat(reportRequestId()).isNotNull());

        JsonNode report = pendingReportRequests().getFirst();
        assertThat(report.get("traceId").asString()).isEqualTo("trace-" + sessionId);
        JsonNode items = report.get("payload").get("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).get("score").asDouble()).isEqualTo(80.5);
        assertThat(items.get(1).get("feedback").asString()).isEqualTo("피드백 2");
        assertThat(report.get("payload").get("intentCounts").get("technology").asInt())
                .isEqualTo(2);
        assertThat(report.get("payload").get("emotionCounts").get("neutral").asInt())
                .isEqualTo(2);
        send("report.finished", reportCompleted(reportRequestId()));
        eventually(() -> assertThat(sessionStatus()).isEqualTo("COMPLETED"));

        eventOutbox.publishPending();
        JsonNode generated = jsonMapper
                .readTree(received("report.generated", userId, 1).getFirst().value())
                .get("payload");
        assertThat(generated.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(generated.get("sessionId").asLong()).isEqualTo(sessionId);
        assertThat(generated.get("totalScore").asDouble()).isEqualTo(75.25);
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT r.idx, r.total_score::float8 AS total, s.completed_at IS NOT NULL AS completed"
                                + " FROM interview_reports r JOIN interview_sessions s ON s.idx = r.session_idx"
                                + " WHERE s.idx = ?",
                        sessionId))
                .containsEntry("idx", generated.get("reportId").asLong())
                .containsEntry("total", 75.25)
                .containsEntry("completed", true);
        assertNoOldEvents();
    }

    // ---------- 요청하는 시점 (7-3) ----------

    @Test
    void 종료할_때_기다리는_문항은_다시_요청하지_않고_요청하지_않은_문항과_실패한_문항만_요청한다() {
        answerQuestions(3);
        saveScoring(1, scoringRequestId(1), null);
        UUID waiting = scoringRequestId(2);
        clearOutbox();

        finish();

        assertThat(pendingScoringRequests())
                .extracting(AnalysisFlowTestSupport::requestedQaLog)
                .containsExactly(qaLogId(1), qaLogId(3));
        assertThat(scoringRequestId(2)).isEqualTo(waiting);
        assertThat(pendingReportRequests()).isEmpty();
    }

    @Test
    void 이미_채점된_이전_답변은_다음_질문을_저장해도_요청하지_않는다() {
        answer(1);
        scoreDirectly(1, 90, "피드백");

        nextQuestion(2);

        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(scoringRequestId(1)).isNull();
    }

    @Test
    void 종료할_때_모두_채점돼_있으면_바로_리포트를_요청하고_대기_중인_질문은_빼고_보낸다() {
        answer(1);
        nextQuestion(2);
        saveScoring(1, scoringRequestId(1), 80.0);
        clearOutbox();

        finish();

        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingReportRequests()).singleElement().satisfies(request -> {
            assertThat(eventId(request)).isEqualTo(reportRequestId());
            assertThat(request.get("payload").get("items").size()).isEqualTo(1);
        });
    }

    @Test
    void 내용이_있는_답변이_없으면_요청하지_않고_늦은_실패가_와도_알리지_않는다() {
        answer(1, " ");
        nextQuestion(2);
        clearOutbox();

        finish();
        saveScoring(1, scoringRequestId(1), null);

        assertThat(sessionStatus()).isEqualTo("NO_ANSWER");
        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingReportRequests()).isEmpty();
        assertThat(pendingNotifications()).isEmpty();
    }

    @Test
    void 요청을_저장하는_트랜잭션이_롤백되면_요청도_남지_않는다() {
        answer(1);

        transactionTemplate.executeWithoutResult(tx -> {
            nextQuestion(2);
            tx.setRollbackOnly();
        });

        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(scoringRequestId(1)).isNull();
    }

    @Test
    void 재분석은_채점되지_않은_문항을_모두_새_번호로_다시_요청하고_1분_안에는_요청하지_않는다() {
        answerQuestions(3);
        saveScoring(1, scoringRequestId(1), 80.0);
        finish();
        UUID waiting = scoringRequestId(2);
        UUID last = scoringRequestId(3);
        clearOutbox();

        finish();
        assertThat(pendingScoringRequests()).as("1분 안").isEmpty();
        finishAgain();

        assertThat(pendingScoringRequests())
                .extracting(AnalysisFlowTestSupport::requestedQaLog)
                .containsExactly(qaLogId(2), qaLogId(3));
        assertThat(scoringRequestId(2)).isNotEqualTo(waiting);
        assertThat(scoringRequestId(3)).isNotEqualTo(last);
    }

    @Test
    void 모두_채점된_면접의_재분석은_리포트를_새_번호로_요청하고_앞_요청의_결과도_받는다() {
        UUID first = finishAllScored(80, 70);
        clearOutbox();

        finishAgain();

        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingReportRequests()).hasSize(1);
        assertThat(reportRequestId()).isNotEqualTo(first);

        saveReport(first, false);
        assertThat(sessionStatus()).as("마지막 요청이 아닌 실패").isEqualTo("ANALYZING");
        saveReport(first, true);
        saveReport(reportRequestId(), true);
        saveReport(reportRequestId(), false);

        assertThat(sessionStatus()).isEqualTo("COMPLETED");
        assertThat(reports()).isEqualTo(1);
        assertThat(pendingNotifications())
                .singleElement()
                .satisfies(message -> assertThat(
                                message.get("payload").get("status").asString())
                        .isEqualTo("COMPLETED"));
    }

    // ---------- 1. 동시에 온 마지막 결과 ----------

    @Test
    void 마지막_채점_결과_2개가_동시에_와도_리포트를_한_번만_요청한다() throws Exception {
        answerQuestions(2);
        finish();
        ScoringResult first = scoring(1, scoringRequestId(1), 80.0);
        ScoringResult second = scoring(2, scoringRequestId(2), 70.0);

        // 세션 행을 잠가 두고 둘 다 기다리게 한 뒤 함께 풀어 준다.
        List<CompletableFuture<Void>> results = transactionTemplate.execute(tx -> {
            lockSession();
            List<CompletableFuture<Void>> waiting = List.of(
                    CompletableFuture.runAsync(() -> resultService.saveScoring(first)),
                    CompletableFuture.runAsync(() -> resultService.saveScoring(second)));
            awaitBlocked(2);
            return waiting;
        });
        for (CompletableFuture<Void> result : results) {
            result.get(10, TimeUnit.SECONDS);
        }

        assertThat(score(1)).isEqualTo(80);
        assertThat(score(2)).isEqualTo(70);
        assertThat(pendingReportRequests()).hasSize(1);
    }

    // ---------- 2. 중복된 결과와 늦은 실패 ----------

    @Test
    void 같은_결과가_두_번_오거나_옛_실패가_늦게_와도_결과가_바뀌지_않는다() {
        answerQuestions(2);
        finish();
        UUID outdated = scoringRequestId(1);
        finishAgain();
        UUID latest = scoringRequestId(1);

        saveScoring(1, outdated, null);
        assertThat(analysisStatus(1)).as("다시 요청한 뒤 온 옛 실패").isEqualTo("ANALYZING");
        assertThat(scoringRequestId(1)).isEqualTo(latest);

        saveScoring(1, latest, 80.0);
        saveScoring(1, latest, 10.0);
        saveScoring(1, outdated, null);
        saveScoring(1, latest, null);
        assertThat(score(1)).isEqualTo(80);
        assertThat(analysisStatus(1)).isEqualTo("COMPLETED");
        assertThat(sessionStatus()).isEqualTo("ANALYZING");

        saveScoring(2, scoringRequestId(2), 70.0);
        saveScoring(2, scoringRequestId(2), 70.0);
        assertThat(pendingReportRequests()).hasSize(1);

        saveReport(reportRequestId(), true);
        saveReport(reportRequestId(), true);
        saveScoring(2, scoringRequestId(2), 10.0);
        assertThat(score(2)).isEqualTo(70);
        assertThat(reports()).isEqualTo(1);
        assertThat(pendingReportRequests()).hasSize(1);
        assertThat(pendingNotifications()).hasSize(1);
        assertThat(sessionStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void 성공_뒤에_같은_요청_번호의_실패가_오면_무시한다() {
        answerQuestions(2);
        finish();
        clearOutbox();

        // 1번은 종료 전에, 2번은 종료하며 보낸 요청이다.
        for (int step = 1; step <= 2; step++) {
            UUID scoringRequest = scoringRequestId(step);
            saveScoring(step, scoringRequest, 80.0);
            saveScoring(step, scoringRequest, null);
            assertThat(score(step)).isEqualTo(80);
            assertThat(analysisStatus(step)).isEqualTo("COMPLETED");
            assertThat(scoringRequestId(step)).isEqualTo(scoringRequest);
        }
        assertThat(sessionStatus()).isEqualTo("ANALYZING");
        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingReportRequests()).hasSize(1);
        assertThat(pendingNotifications()).isEmpty();

        UUID reportRequest = reportRequestId();
        saveReport(reportRequest, true);
        saveReport(reportRequest, false);

        assertThat(sessionStatus()).isEqualTo("COMPLETED");
        assertThat(reports()).isEqualTo(1);
        assertThat(reportRequestId()).isEqualTo(reportRequest);
        assertThat(pendingReportRequests()).hasSize(1);
        assertThat(pendingNotifications())
                .singleElement()
                .satisfies(message -> assertThat(
                                message.get("payload").get("status").asString())
                        .isEqualTo("COMPLETED"));
    }

    // ---------- 3. Kafka 중단 ----------

    @Test
    void Kafka가_멈췄다_살아나면_밀린_요청이_같은_내용으로_순서대로_전달된다() {
        eventOutbox.publishPending();
        answerQuestions(3);
        finish();
        List<JsonNode> waiting = pendingScoringRequests();
        assertThat(waiting).hasSize(3);

        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
        try {
            eventOutbox.publishPending();
            assertThat(pendingScoringRequests()).isEqualTo(waiting);
        } finally {
            kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
        }

        eventually(() -> {
            eventOutbox.publishPending();
            assertThat(pendingScoringRequests()).isEmpty();
        });
        // 확인을 받지 못한 메시지는 브로커가 받았을 수도 있어 두 번 나갈 수 있다. 내용은 같다.
        List<JsonNode> delivered = received("scoring.requested", sessionId, 3).stream()
                .map(record -> jsonMapper.readTree(record.value()))
                .distinct()
                .toList();
        assertThat(delivered).isEqualTo(waiting);
    }

    // ---------- 4. 채점·리포트 실패와 재분석 ----------

    @Test
    void 끝내_실패한_문항이_있으면_리포트_없이_한_번만_실패로_알리고_재분석하면_빠진_문항만_요청한다() {
        answerQuestions(3);
        finish();
        saveScoring(2, scoringRequestId(2), 70.0);
        UUID beforeFinish = scoringRequestId(1);
        clearOutbox();

        saveScoring(1, beforeFinish, null);
        assertThat(pendingScoringRequests())
                .as("종료 전에 보낸 요청의 실패는 한 번 더 요청")
                .extracting(AnalysisFlowTestSupport::requestedQaLog)
                .containsExactly(qaLogId(1));
        assertThat(scoringRequestId(1)).isNotEqualTo(beforeFinish);
        assertThat(sessionStatus()).isEqualTo("ANALYZING");

        saveScoring(1, beforeFinish, null);
        assertThat(sessionStatus()).as("같은 실패가 두 번").isEqualTo("ANALYZING");
        saveScoring(1, scoringRequestId(1), null);
        saveScoring(3, scoringRequestId(3), null);
        assertThat(sessionStatus()).isEqualTo("FAILED");
        assertThat(analysisStatus(1)).isEqualTo("FAILED");
        assertThat(analysisStatus(3)).isEqualTo("FAILED");
        assertThat(pendingReportRequests()).isEmpty();
        assertThat(reports()).isZero();
        assertThat(pendingNotifications())
                .singleElement()
                .satisfies(message -> assertThat(
                                message.get("payload").get("status").asString())
                        .isEqualTo("FAILED"));

        clearOutbox();
        finish();
        assertThat(sessionStatus()).isEqualTo("ANALYZING");
        assertThat(pendingScoringRequests())
                .extracting(AnalysisFlowTestSupport::requestedQaLog)
                .containsExactly(qaLogId(1), qaLogId(3));
        saveScoring(1, scoringRequestId(1), 80.0);
        saveScoring(3, scoringRequestId(3), 60.0);
        assertThat(pendingReportRequests()).hasSize(1);
    }

    @Test
    void 재분석하며_보낸_요청의_실패는_종료_뒤_요청의_실패다() {
        answer(1);
        finish();
        finishAgain();
        clearOutbox();

        saveScoring(1, scoringRequestId(1), null);

        assertThat(sessionStatus()).isEqualTo("FAILED");
        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingNotifications()).hasSize(1);
    }

    @Test
    void 진행_중에_실패한_문항은_FAILED로_두고_세션은_그대로다() {
        answer(1);
        nextQuestion(2);
        clearOutbox();

        saveScoring(1, scoringRequestId(1), null);

        assertThat(analysisStatus(1)).isEqualTo("FAILED");
        assertThat(sessionStatus()).isEqualTo("IN_PROGRESS");
        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingNotifications()).isEmpty();
    }

    @Test
    void 리포트가_실패하면_실패로_알리고_재분석하면_리포트만_다시_요청한다() {
        UUID failed = finishAllScored(80, 70);
        clearOutbox();

        saveReport(failed, false);
        saveReport(failed, false);

        assertThat(sessionStatus()).isEqualTo("FAILED");
        assertThat(reportRequestId()).isNull();
        assertThat(pendingNotifications()).hasSize(1);

        clearOutbox();
        finish();
        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingReportRequests()).hasSize(1);
        saveReport(reportRequestId(), true);
        assertThat(sessionStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void 분석_타임아웃으로_실패한_뒤_온_결과도_저장하고_리포트까지_진행한다() {
        answerQuestions(2);
        finish();
        LocalDateTime later = LocalDateTime.now().plusMinutes(11);
        clearOutbox();
        timeoutService.failTimedOutSessions(later);
        assertThat(sessionStatus()).isEqualTo("FAILED");
        assertThat(pendingNotifications()).hasSize(1);

        saveScoring(1, scoringRequestId(1), 80.0);
        saveScoring(2, scoringRequestId(2), 70.0);
        assertThat(pendingReportRequests()).hasSize(1);
        saveReport(reportRequestId(), true);

        assertThat(sessionStatus()).isEqualTo("COMPLETED");
        assertThat(pendingNotifications())
                .extracting(message -> message.get("payload").get("status").asString())
                .containsExactly("FAILED", "COMPLETED");
    }

    @Test
    void 총점은_문항_점수_평균을_소수_둘째_자리에서_반올림한다() {
        UUID requestId = finishAllScored(80.01, 80.02);

        saveReport(requestId, true);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT total_score FROM interview_reports WHERE session_idx = ?", BigDecimal.class, sessionId))
                .isEqualByComparingTo("80.02");
    }

    // ---------- 5. 탈퇴 ----------

    @Test
    void 처리_중에_탈퇴하면_보내지_않은_요청을_지우고_늦게_온_결과를_버린다(CapturedOutput output) {
        answerQuestions(2);
        finish();
        ScoringResult scored = scoring(1, scoringRequestId(1), 80.0);
        long qaLogId = qaLogId(1);
        assertThat(pendingScoringRequests()).hasSize(2);
        transactionTemplate.executeWithoutResult(tx -> jdbcTemplate.update(
                "INSERT INTO event_outbox (topic, message_key, event_id, trace_id, message)"
                        + " VALUES ('report.generated', ?, gen_random_uuid(), 't', '{}')",
                String.valueOf(userId)));

        withdrawnUserService.deleteInterviews(userId);
        assertThat(outboxRows()).isZero();
        resultService.saveScoring(scored);
        saveReport(UUID.randomUUID(), true);

        assertThat(outboxRows()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM interview_qa_logs WHERE idx = ?", Integer.class, qaLogId))
                .isZero();
        assertThat(output)
                .contains("Session not found, scoring result discarded. sessionId=" + sessionId)
                .contains("Session not found, report result discarded. sessionId=" + sessionId);
    }

    @Test
    void 요청을_저장하던_트랜잭션과_탈퇴가_겹쳐도_요청이_남지_않는다() throws Exception {
        answerQuestions(2);

        CompletableFuture<Void> withdrawal = transactionTemplate.execute(tx -> {
            finish();
            CompletableFuture<Void> waiting =
                    CompletableFuture.runAsync(() -> withdrawnUserService.deleteInterviews(userId));
            awaitBlocked(1);
            return waiting;
        });
        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(outboxRows()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM interview_sessions WHERE idx = ?", Integer.class, sessionId))
                .isZero();
    }

    // ---------- 6. 옛 방식과 섞인 면접 ----------

    @Test
    void 옛_방식이_DB에_점수를_쓴_문항이_섞여도_계약에_맞는_리포트_요청까지_진행한다() {
        answerQuestions(4);
        scoreDirectly(1, 90, null);
        scoreDirectly(2, 80, "");
        // 태그가 배열이 아니거나 계약에 없는 분류여도 막히지 않는다.
        jdbcTemplate.update(
                "UPDATE interview_qa_logs SET answer_intents = 'null', answer_emotions ="
                        + " '[{\"category\": \"neutral\"}, {\"category\": \"happy\"}, {}]' WHERE idx = ?",
                qaLogId(1));
        clearOutbox();
        finish();
        assertThat(pendingScoringRequests())
                .extracting(AnalysisFlowTestSupport::requestedQaLog)
                .containsExactly(qaLogId(4));

        saveScoring(3, scoringRequestId(3), 70.0);
        saveScoring(4, scoringRequestId(4), 60.0);

        JsonNode payload = pendingReportRequests().getFirst().get("payload");
        assertThat(payload.get("items").size()).isEqualTo(4);
        assertThat(payload.get("items").get(0).get("feedback").asString()).isNotBlank();
        assertThat(payload.get("items").get(1).get("feedback").asString()).isNotBlank();
        assertThat(payload.get("intentCounts").propertyNames()).containsExactly("technology");
        assertThat(payload.get("emotionCounts").propertyNames()).containsExactly("neutral");
        saveReport(reportRequestId(), true);
        assertThat(sessionStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void 요청한_뒤_옛_방식이_먼저_점수를_쓰면_점수를_바꾸지_않고_리포트를_요청한다() {
        answerQuestions(2);
        finish();
        scoreDirectly(1, 90, "옛 피드백");
        scoreDirectly(2, 80, "옛 피드백");

        saveScoring(1, scoringRequestId(1), 10.0);

        assertThat(score(1)).isEqualTo(90);
        assertThat(pendingReportRequests()).hasSize(1);
    }

    @Test
    void 실패_결과가_왔는데_옛_방식이_이미_점수를_썼으면_실패로_처리하지_않고_리포트를_요청한다() {
        answerQuestions(2);
        finish();
        scoreDirectly(1, 90, "옛 피드백");
        scoreDirectly(2, 80, "옛 피드백");

        // 1번은 종료 전에, 2번은 종료하며 보낸 요청이다.
        saveScoring(1, scoringRequestId(1), null);
        assertThat(pendingReportRequests()).hasSize(1);
        saveScoring(2, scoringRequestId(2), null);

        assertThat(pendingReportRequests()).hasSize(1);
        assertThat(analysisStatus(1)).isEqualTo("COMPLETED");
        assertThat(analysisStatus(2)).isEqualTo("COMPLETED");
        assertThat(sessionStatus()).isEqualTo("ANALYZING");
        assertThat(pendingNotifications()).isEmpty();
    }

    @Test
    void 옛_방식이_리포트까지_만들었으면_다시_만들지도_알리지도_않는다() {
        UUID requestId = finishAllScored(80, 70);
        jdbcTemplate.update("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, 75, '{"expertise": 80, "logic": 80, "communication": 80, "attitude": 80}', '옛 총평', '[]', '[]')
                """, sessionId);
        jdbcTemplate.update("UPDATE interview_sessions SET status = 'COMPLETED' WHERE idx = ?", sessionId);

        saveReport(requestId, true);
        saveReport(requestId, false);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT overall_feedback FROM interview_reports WHERE session_idx = ?",
                        String.class,
                        sessionId))
                .isEqualTo("옛 총평");
        assertThat(sessionStatus()).isEqualTo("COMPLETED");
        assertThat(pendingNotifications()).isEmpty();
    }

    // ---------- helpers ----------

    /** 두 문항을 모두 채점하고 종료한다. 리포트 요청 번호를 돌려준다. */
    private UUID finishAllScored(double first, double second) {
        answerQuestions(2);
        finish();
        saveScoring(1, scoringRequestId(1), first);
        saveScoring(2, scoringRequestId(2), second);
        return reportRequestId();
    }

    /** @param score 실패면 null */
    private void saveScoring(int step, UUID requestId, Double score) {
        resultService.saveScoring(scoring(step, requestId, score));
    }

    private ScoringResult scoring(int step, UUID requestId, Double score) {
        return new ScoringResult(
                sessionId,
                qaLogId(step),
                requestId,
                score == null
                        ? null
                        : new ScoringResult.Score(
                                BigDecimal.valueOf(score),
                                "피드백",
                                "요약",
                                List.of(new ScoringResult.Tag("답변", "", "technology")),
                                List.of()));
    }

    private void saveReport(UUID requestId, boolean completed) {
        resultService.saveReport(new ReportResult(
                sessionId,
                requestId,
                completed
                        ? new ReportResult.Report(
                                new CategoryScores(80.0, 78.0, 85.0, 88.0), "총평", List.of("강점"), List.of("약점"))
                        : null));
    }

    private int outboxRows() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE message_key IN (?, ?)",
                Integer.class,
                String.valueOf(sessionId),
                String.valueOf(userId));
    }

    private void lockSession() {
        jdbcTemplate.queryForObject(
                "SELECT idx FROM interview_sessions WHERE idx = ? FOR UPDATE", Long.class, sessionId);
    }

    /** 다른 연결 {@code count}개가 행 잠금을 기다릴 때까지 본다. */
    private void awaitBlocked(int count) {
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbcTemplate.queryForObject("""
                        SELECT COUNT(*) FROM pg_stat_activity
                         WHERE wait_event_type = 'Lock' AND query LIKE '%interview_sessions%'
                        """, Integer.class) >= count);
    }
}
