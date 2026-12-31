package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.EventEnvelope;
import com.aiinterview.aiinterviewbackend.global.kafka.EventOutbox;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 채점·리포트 요청을 아웃박스에 저장하고, 문항·세션에 그 요청의 번호를 적는다 (설계 문서 3-3의 7-3).
 *
 * <p>모두 <b>세션 행을 잠근 트랜잭션 안에서</b> 부른다. 옛 방식의 AI Worker는 이 잠금 없이 점수를 직접 쓰므로 문항은 조건부로 갱신한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class AnalysisRequester {

    /** 채점된 문항 */
    static final String SCORED = "(analysis_status = 'COMPLETED' AND score IS NOT NULL)";

    /** 채점해야 하는데 아직 점수가 없는 문항 */
    static final String UNSCORED = "(analysis_status <> 'SKIPPED' AND NOT " + SCORED + ")";

    static final Set<String> INTENT_CATEGORIES = Set.of("technology", "attitude", "background", "personality", "etc");
    static final Set<String> EMOTION_CATEGORIES = Set.of("positive", "negative", "neutral");

    /** 계약은 빈 피드백을 거부하지만 DB에는 피드백 없이 채점된 문항이 있을 수 있다. 그 문항 때문에 리포트가 막히지 않게 대신 넣는다. */
    private static final String NO_FEEDBACK = "저장된 피드백이 없습니다.";

    private final JdbcTemplate jdbcTemplate;
    private final EventOutbox outbox;

    private record ScoringRequested(
            long sessionId,
            long qaLogId,
            String occupation,
            String experience,
            String questionText,
            String answerText,
            Long knowledgeId) {}

    private record ReportRequested(
            long sessionId,
            String occupation,
            String experience,
            List<Item> items,
            Map<String, Long> intentCounts,
            Map<String, Long> emotionCounts) {

        private record Item(
                int step,
                String questionType,
                String questionText,
                String answerText,
                BigDecimal score,
                String feedback) {}
    }

    /**
     * 문항 하나의 채점을 요청한다.
     *
     * @param requestedAt 면접을 끝내며 보내는 요청이면 그 {@code finished_at}과 같은 값. 실패했을 때 종료 전에 보낸 요청인지 가린다
     * @return 이미 채점돼 요청하지 않았으면 {@code false}
     */
    boolean requestScoring(long sessionId, long qaLogId, LocalDateTime requestedAt) {
        UUID requestId = UUID.randomUUID();
        // ANALYZING이어야 옛 방식의 AI Worker가 이미 채점 중이던 점수도 저장된다.
        List<ScoringRequested> requested = jdbcTemplate.query(
                """
                UPDATE interview_qa_logs q
                   SET scoring_request_id = ?, scoring_requested_at = ?, analysis_status = 'ANALYZING'
                  FROM interview_sessions s
                 WHERE q.idx = ? AND q.session_idx = ? AND s.idx = q.session_idx AND %s
                RETURNING s.occupation, s.experience, q.question_text, q.answer_text, q.knowledge_idx
                """.formatted(UNSCORED),
                (rs, rowNum) -> new ScoringRequested(
                        sessionId,
                        qaLogId,
                        rs.getString("occupation"),
                        rs.getString("experience"),
                        rs.getString("question_text"),
                        rs.getString("answer_text"),
                        rs.getObject("knowledge_idx", Long.class)),
                requestId,
                requestedAt,
                qaLogId,
                sessionId);
        if (requested.isEmpty()) {
            return false;
        }
        outbox.save(
                KafkaTopics.SCORING_REQUESTED,
                String.valueOf(sessionId),
                EventEnvelope.now(requestId, "SCORING_REQUESTED", requested.getFirst()));
        log.info("Scoring requested. sessionId={}, qaLogId={}, requestId={}", sessionId, qaLogId, requestId);
        return true;
    }

    /**
     * 면접을 끝낼 때 남은 채점을 요청한다. 모두 채점돼 있으면 리포트를 요청한다.
     *
     * @param finishedAt 세션에 적은 {@code finished_at}
     * @param reanalysis {@code finish} 재호출. 결과를 기다리는 중인 문항도 새 번호로 다시 요청한다
     */
    void requestOnFinish(long sessionId, LocalDateTime finishedAt, boolean reanalysis) {
        List<Long> targets = jdbcTemplate.queryForList(
                "SELECT idx FROM interview_qa_logs WHERE session_idx = ? AND " + UNSCORED
                        + " AND (? OR scoring_request_id IS NULL OR analysis_status = 'FAILED') ORDER BY step",
                Long.class,
                sessionId,
                reanalysis);
        targets.forEach(qaLogId -> requestScoring(sessionId, qaLogId, finishedAt));
        if (allScored(sessionId)) {
            requestReport(sessionId);
        }
    }

    /** {@code SKIPPED}를 뺀 모든 문항이 채점됐는지. 그런 문항이 하나도 없으면 {@code false} */
    boolean allScored(long sessionId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT bool_and(" + SCORED + ") FROM interview_qa_logs"
                        + " WHERE session_idx = ? AND analysis_status <> 'SKIPPED'",
                Boolean.class,
                sessionId));
    }

    void requestReport(long sessionId) {
        UUID requestId = UUID.randomUUID();
        List<ReportRequested.Item> items = jdbcTemplate.query(
                """
                SELECT step, question_type, question_text, answer_text, score, ai_feedback
                  FROM interview_qa_logs WHERE session_idx = ? AND %s ORDER BY step
                """.formatted(SCORED),
                (rs, rowNum) -> new ReportRequested.Item(
                        rs.getInt("step"),
                        rs.getString("question_type"),
                        rs.getString("question_text"),
                        rs.getString("answer_text"),
                        rs.getBigDecimal("score"),
                        feedbackOrDefault(rs.getString("ai_feedback"))),
                sessionId);
        ReportRequested payload = jdbcTemplate.queryForObject(
                "UPDATE interview_sessions SET report_request_id = ? WHERE idx = ? RETURNING occupation, experience",
                (rs, rowNum) -> new ReportRequested(
                        sessionId,
                        rs.getString("occupation"),
                        rs.getString("experience"),
                        items,
                        countTags(sessionId, "answer_intents", INTENT_CATEGORIES),
                        countTags(sessionId, "answer_emotions", EMOTION_CATEGORIES)),
                requestId,
                sessionId);
        outbox.save(
                KafkaTopics.REPORT_REQUESTED,
                String.valueOf(sessionId),
                EventEnvelope.now(requestId, "REPORT_REQUESTED", payload));
        log.info("Report requested. sessionId={}, items={}, requestId={}", sessionId, items.size(), requestId);
    }

    private static String feedbackOrDefault(String feedback) {
        return feedback == null || feedback.isBlank() ? NO_FEEDBACK : feedback;
    }

    /** 분류별 태그 수. 태그가 없거나 배열이 아닌 문항은 세지 않고, 계약에 없는 분류는 뺀다. */
    private Map<String, Long> countTags(long sessionId, String column, Set<String> categories) {
        return jdbcTemplate
                .query(
                        """
                        SELECT category #>> '{}' AS category, COUNT(*) AS tags
                          FROM interview_qa_logs, jsonb_path_query(%s, '$[*].category') AS category
                         WHERE session_idx = ? AND %s GROUP BY 1
                        """.formatted(column, SCORED),
                        (rs, rowNum) -> Map.entry(String.valueOf(rs.getString("category")), rs.getLong("tags")),
                        sessionId)
                .stream()
                .filter(entry -> categories.contains(entry.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
