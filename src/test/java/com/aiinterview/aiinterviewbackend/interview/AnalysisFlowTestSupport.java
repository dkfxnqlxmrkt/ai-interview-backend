package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.global.kafka.EventOutbox;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewTxService;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.awaitility.core.ThrowingRunnable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 채점·리포트 흐름 테스트의 공통 준비와 확인. 보낼 메시지를 읽는 도우미는 모두 계약 스키마로 검증한다. */
abstract class AnalysisFlowTestSupport {

    static final Duration REANALYSIS_INTERVAL = Duration.ofMinutes(1);
    static final int MAX_QUESTIONS = 5;

    @Autowired
    InterviewTxService txService;

    @Autowired
    EventOutbox eventOutbox;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    KafkaAdmin kafkaAdmin;

    long userId;
    long sessionId;

    @BeforeEach
    void startInterview() {
        userId = TestUsers.newId();
        sessionId = txService
                .createSession(userId, Occupation.ICT, Experience.EXPERIENCED, question(1), MAX_QUESTIONS)
                .sessionId();
    }

    // ---------- 면접 진행 ----------

    static GeneratedQuestion question(int step) {
        return new GeneratedQuestion(QuestionType.MAIN, "질문 " + step, step == 1 ? 381L : null, null);
    }

    void answer(int step) {
        answer(step, "답변 " + step);
    }

    void answer(int step, String text) {
        txService.submitAnswer(userId, sessionId, qaLogId(step), text, 30);
    }

    void nextQuestion(int step) {
        txService.appendQuestion(userId, sessionId, step, question(step), MAX_QUESTIONS);
    }

    /** 1번부터 {@code count}번까지 답변한다. 마지막 답변 뒤에는 다음 질문을 받지 않는다. */
    void answerQuestions(int count) {
        for (int step = 1; step <= count; step++) {
            if (step > 1) {
                nextQuestion(step);
            }
            answer(step);
        }
    }

    void finish() {
        txService.finish(userId, sessionId, REANALYSIS_INTERVAL);
    }

    /** 재분석 간격(1분)이 지난 것으로 만들고 다시 종료한다. */
    void finishAgain() {
        jdbcTemplate.update(
                "UPDATE interview_sessions SET finished_at = finished_at - interval '2 minutes' WHERE idx = ?",
                sessionId);
        jdbcTemplate.update(
                "UPDATE interview_qa_logs SET scoring_requested_at = scoring_requested_at - interval '2 minutes'"
                        + " WHERE session_idx = ?",
                sessionId);
        finish();
    }

    /** 옛 방식의 AI Worker처럼 세션을 잠그지 않고 점수를 직접 쓴다. */
    void scoreDirectly(int step, double score, String feedback) {
        jdbcTemplate.update("""
                UPDATE interview_qa_logs SET score = ?, ai_feedback = ?, answer_summary = '요약', analysis_status = 'COMPLETED'
                 WHERE session_idx = ? AND step = ?
                """, score, feedback, sessionId, step);
    }

    // ---------- AI Worker의 결과 ----------

    String scoringCompleted(int step, UUID requestId, double score) {
        return result("scoring.finished--completed", requestId, payload -> {
            payload.put("qaLogId", qaLogId(step));
            payload.put("score", score);
            payload.put("feedback", "피드백 " + step);
        });
    }

    String scoringFailed(int step, UUID requestId) {
        return result("scoring.finished--failed", requestId, payload -> payload.put("qaLogId", qaLogId(step)));
    }

    String reportCompleted(UUID requestId) {
        return result("report.finished--completed", requestId, payload -> {});
    }

    String reportFailed(UUID requestId) {
        return result("report.finished--failed", requestId, payload -> {});
    }

    private String result(String example, UUID requestId, Consumer<ObjectNode> change) {
        ObjectNode body = (ObjectNode) jsonMapper.readTree(Contracts.read("events/examples/" + example + ".json"));
        body.put("eventId", UUID.randomUUID().toString());
        body.put("traceId", "trace-" + sessionId);
        ObjectNode payload = (ObjectNode) body.get("payload");
        payload.put("sessionId", sessionId);
        payload.put("requestId", requestId.toString());
        change.accept(payload);
        String message = body.toString();
        Contracts.assertValid("events/" + example.substring(0, example.indexOf("--")) + ".schema.json", message);
        return message;
    }

    /** 결과를 Kafka로 보낸다. 처리될 때까지 기다리지 않는다. */
    void send(String topic, String message) {
        kafkaTemplate.send(topic, String.valueOf(sessionId), message).join();
    }

    // ---------- 확인 ----------

    long qaLogId(int step) {
        return jdbcTemplate.queryForObject(
                "SELECT idx FROM interview_qa_logs WHERE session_idx = ? AND step = ?", Long.class, sessionId, step);
    }

    UUID scoringRequestId(int step) {
        return jdbcTemplate.queryForObject(
                "SELECT scoring_request_id FROM interview_qa_logs WHERE session_idx = ? AND step = ?",
                UUID.class,
                sessionId,
                step);
    }

    UUID reportRequestId() {
        return jdbcTemplate.queryForObject(
                "SELECT report_request_id FROM interview_sessions WHERE idx = ?", UUID.class, sessionId);
    }

    String sessionStatus() {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM interview_sessions WHERE idx = ?", String.class, sessionId);
    }

    String analysisStatus(int step) {
        return jdbcTemplate.queryForObject(
                "SELECT analysis_status FROM interview_qa_logs WHERE session_idx = ? AND step = ?",
                String.class,
                sessionId,
                step);
    }

    Double score(int step) {
        return jdbcTemplate.queryForObject(
                "SELECT score FROM interview_qa_logs WHERE session_idx = ? AND step = ?",
                Double.class,
                sessionId,
                step);
    }

    int reports() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_reports WHERE session_idx = ?", Integer.class, sessionId);
    }

    /** 아웃박스에 남아 있는 이 면접의 채점 요청 */
    List<JsonNode> pendingScoringRequests() {
        return pending("scoring.requested", sessionId);
    }

    List<JsonNode> pendingReportRequests() {
        return pending("report.requested", sessionId);
    }

    /** 아웃박스에 남아 있는 이 회원의 {@code report.generated} */
    List<JsonNode> pendingNotifications() {
        return pending("report.generated", userId);
    }

    private List<JsonNode> pending(String topic, long key) {
        return jdbcTemplate
                .queryForList(
                        "SELECT message FROM event_outbox WHERE topic = ? AND message_key = ? ORDER BY idx",
                        String.class,
                        topic,
                        String.valueOf(key))
                .stream()
                .map(message -> valid(topic, message))
                .toList();
    }

    /** 이 면접·회원의 대기 중인 메시지를 비운다. 앞 단계의 요청을 보낸 것으로 치고 다음 단계만 볼 때 쓴다. */
    void clearOutbox() {
        jdbcTemplate.update(
                "DELETE FROM event_outbox WHERE message_key IN (?, ?)",
                String.valueOf(sessionId),
                String.valueOf(userId));
    }

    List<ConsumerRecord<String, String>> received(String topic, long key, int expected) {
        List<ConsumerRecord<String, String>> records =
                KafkaTestRecords.receive(kafkaAdmin, topic, String.valueOf(key), expected);
        if (!topic.endsWith(".dlq")) {
            records.forEach(record -> valid(topic, record.value()));
        }
        return records;
    }

    JsonNode valid(String topic, String message) {
        Contracts.assertValid("events/" + topic + ".schema.json", message);
        return jsonMapper.readTree(message);
    }

    static UUID eventId(JsonNode message) {
        return UUID.fromString(message.get("eventId").asString());
    }

    static long requestedQaLog(JsonNode message) {
        return message.get("payload").get("qaLogId").asLong();
    }

    void eventually(ThrowingRunnable assertion) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(assertion);
    }

    void assertNoOldEvents() {
        assertThat(received("answer.submitted", sessionId, 0)).isEmpty();
        assertThat(received("interview.completed", sessionId, 0)).isEmpty();
    }
}
