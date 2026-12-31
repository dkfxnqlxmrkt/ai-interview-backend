package com.aiinterview.aiinterviewbackend.interview.application;

import static com.aiinterview.aiinterviewbackend.interview.application.AnalysisRequester.SCORED;
import static com.aiinterview.aiinterviewbackend.interview.application.AnalysisRequester.UNSCORED;

import com.aiinterview.aiinterviewbackend.global.kafka.EventOutbox;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI Worker가 보낸 채점·리포트 결과를 저장하고 다음 단계로 넘긴다 (설계 문서 3-3의 7-4). 같은 결과가 여러 번 와도 결과가 같다.
 *
 * <p>같은 세션의 결과·종료·탈퇴 처리와 순서를 맞추려고 세션 행을 먼저 잠근다. 옛 방식의 AI Worker는 이 잠금 없이 점수를 쓰므로 문항은 아직 점수가 없을
 * 때만 갱신한다. 잠금을 오래 기다리면 실패로 끝내 재시도한다. Consumer가 {@code max.poll.interval.ms}를 넘기지 않게 하기 위해서다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisResultService {

    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper jsonMapper;
    private final AnalysisRequester requester;
    private final EventOutbox outbox;

    private record Session(long id, long userId, SessionStatus status, LocalDateTime finishedAt, UUID reportRequestId) {

        /** 리포트를 기다리는 중. 분석 타임아웃으로 {@code FAILED}가 된 뒤에 온 결과도 이어서 처리한다. */
        boolean awaitingReport() {
            return status == SessionStatus.ANALYZING || status == SessionStatus.FAILED;
        }
    }

    private record ScoringRequest(UUID id, LocalDateTime requestedAt) {}

    @Transactional(timeout = 30)
    public void saveScoring(ScoringResult result) {
        Session session = lock(result.sessionId());
        if (session == null) {
            log.warn(
                    "Session not found, scoring result discarded. sessionId={}, qaLogId={}",
                    result.sessionId(),
                    result.qaLogId());
            return;
        }
        ScoringRequest request = findRequest(result);
        if (result.score() != null) {
            boolean saved = saveScore(result);
            log.info(
                    "Scoring result {}. sessionId={}, qaLogId={}",
                    saved ? "saved" : "ignored, already scored",
                    session.id(),
                    result.qaLogId());
        } else if (!result.requestId().equals(request.id())) {
            log.info(
                    "Outdated scoring failure ignored. sessionId={}, qaLogId={}, requestId={}",
                    session.id(),
                    result.qaLogId(),
                    result.requestId());
            return;
        } else if (retryOrFail(session, result.qaLogId(), request)) {
            return;
        }
        // 옛 방식의 AI Worker가 점수를 직접 썼다면 확인할 기회가 없었으므로, 저장한 것이 없어도 확인한다.
        if (session.awaitingReport()
                && session.reportRequestId() == null
                && requester.allScored(session.id())
                && !reportExists(session.id())) {
            requester.requestReport(session.id());
        }
    }

    @Transactional(timeout = 30)
    public void saveReport(ReportResult result) {
        Session session = lock(result.sessionId());
        if (session == null) {
            log.warn("Session not found, report result discarded. sessionId={}", result.sessionId());
            return;
        }
        if (result.report() == null) {
            failReport(session, result.requestId());
            return;
        }
        if (!session.awaitingReport() && session.status() != SessionStatus.COMPLETED) {
            throw new InvalidEventException("리포트를 요청하지 않은 면접입니다. status=" + session.status());
        }
        BigDecimal totalScore = jdbcTemplate.queryForObject(
                "SELECT round(avg(score), 2) FROM interview_qa_logs WHERE session_idx = ? AND " + SCORED,
                BigDecimal.class,
                session.id());
        Long reportId = insertReport(session.id(), totalScore, result.report());
        if (reportId == null) {
            log.info("Report result ignored, report already exists. sessionId={}", session.id());
            return;
        }
        jdbcTemplate.update(
                "UPDATE interview_sessions SET status = 'COMPLETED', completed_at = ? WHERE idx = ?",
                LocalDateTime.now(),
                session.id());
        outbox.save(
                KafkaTopics.REPORT_GENERATED,
                String.valueOf(session.userId()),
                ReportGeneratedPayload.completed(session.id(), session.userId(), reportId, totalScore));
        log.info("Report saved. sessionId={}, reportId={}", session.id(), reportId);
    }

    private Session lock(long sessionId) {
        return DataAccessUtils.singleResult(jdbcTemplate.query(
                """
                SELECT idx, user_idx, status, finished_at, report_request_id
                  FROM interview_sessions WHERE idx = ? FOR UPDATE
                """,
                (rs, rowNum) -> new Session(
                        rs.getLong("idx"),
                        rs.getLong("user_idx"),
                        SessionStatus.valueOf(rs.getString("status")),
                        rs.getObject("finished_at", LocalDateTime.class),
                        rs.getObject("report_request_id", UUID.class)),
                sessionId));
    }

    private ScoringRequest findRequest(ScoringResult result) {
        List<ScoringRequest> requests = jdbcTemplate.query(
                "SELECT scoring_request_id, scoring_requested_at FROM interview_qa_logs"
                        + " WHERE idx = ? AND session_idx = ?",
                (rs, rowNum) -> new ScoringRequest(
                        rs.getObject("scoring_request_id", UUID.class),
                        rs.getObject("scoring_requested_at", LocalDateTime.class)),
                result.qaLogId(),
                result.sessionId());
        if (requests.isEmpty()) {
            throw new InvalidEventException("이 면접의 문항이 아닙니다. qaLogId=" + result.qaLogId());
        }
        return requests.getFirst();
    }

    private boolean saveScore(ScoringResult result) {
        ScoringResult.Score score = result.score();
        return jdbcTemplate.update(
                        """
                        UPDATE interview_qa_logs
                           SET score = ?, ai_feedback = ?, answer_summary = ?,
                               answer_intents = ?::jsonb, answer_emotions = ?::jsonb, analysis_status = 'COMPLETED'
                         WHERE idx = ? AND\s""" + UNSCORED,
                        score.score(),
                        score.feedback(),
                        score.summary(),
                        jsonMapper.writeValueAsString(score.intents()),
                        jsonMapper.writeValueAsString(score.emotions()),
                        result.qaLogId())
                == 1;
    }

    /**
     * 마지막 요청의 채점 실패를 처리한다. 종료 전에 보낸 요청이면 한 번 더 요청하고, 종료 뒤에 보낸 요청이면 분석 실패로 끝낸다.
     *
     * @return 옛 방식의 AI Worker가 이미 점수를 저장해 실패로 처리하지 않았으면 {@code false}
     */
    private boolean retryOrFail(Session session, long qaLogId, ScoringRequest request) {
        if (session.awaitingReport() && request.requestedAt().isBefore(session.finishedAt())) {
            LocalDateTime now = LocalDateTime.now();
            // Pod마다 시계가 달라도 다시 보낸 요청이 종료 전 요청으로 보이지 않게 한다.
            return requester.requestScoring(
                    session.id(), qaLogId, now.isBefore(session.finishedAt()) ? session.finishedAt() : now);
        }
        int failed = jdbcTemplate.update(
                "UPDATE interview_qa_logs SET analysis_status = 'FAILED' WHERE idx = ? AND " + UNSCORED, qaLogId);
        if (failed == 0) {
            return false;
        }
        log.warn("Scoring failed. sessionId={}, qaLogId={}", session.id(), qaLogId);
        failSession(session);
        return true;
    }

    private void failReport(Session session, UUID requestId) {
        if (!requestId.equals(session.reportRequestId())) {
            log.info("Outdated report failure ignored. sessionId={}, requestId={}", session.id(), requestId);
            return;
        }
        // AI Worker가 같은 요청을 다시 처리하면 성공한 뒤에 같은 번호의 실패가 올 수 있다.
        if (reportExists(session.id())) {
            log.info("Report failure ignored, report already exists. sessionId={}", session.id());
            return;
        }
        log.warn("Report generation failed. sessionId={}", session.id());
        jdbcTemplate.update("UPDATE interview_sessions SET report_request_id = NULL WHERE idx = ?", session.id());
        failSession(session);
    }

    /** 분석 중일 때만 {@code FAILED}로 바꾸고 알린다. 여러 문항이 차례로 실패해도 알림은 한 번이다. */
    private void failSession(Session session) {
        int failed = jdbcTemplate.update(
                "UPDATE interview_sessions SET status = 'FAILED' WHERE idx = ? AND status = 'ANALYZING'", session.id());
        if (failed == 1) {
            outbox.save(
                    KafkaTopics.REPORT_GENERATED,
                    String.valueOf(session.userId()),
                    ReportGeneratedPayload.failed(session.id(), session.userId()));
        }
    }

    private boolean reportExists(long sessionId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM interview_reports WHERE session_idx = ?)", Boolean.class, sessionId));
    }

    /** @return 리포트 번호. 이미 있으면 새로 만들지 않고 null */
    private Long insertReport(long sessionId, BigDecimal totalScore, ReportResult.Report report) {
        return DataAccessUtils.singleResult(jdbcTemplate.queryForList(
                """
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, ?, ?::jsonb, ?, ?::jsonb, ?::jsonb)
                ON CONFLICT (session_idx) DO NOTHING
                RETURNING idx
                """,
                Long.class,
                sessionId,
                totalScore,
                jsonMapper.writeValueAsString(report.categoryScores()),
                report.overallFeedback(),
                jsonMapper.writeValueAsString(report.strengths()),
                jsonMapper.writeValueAsString(report.weaknesses())));
    }
}
