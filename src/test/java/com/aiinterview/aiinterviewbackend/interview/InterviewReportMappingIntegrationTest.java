package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.interview.domain.CategoryScores;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLogRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReport;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReportRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * AI Worker가 기록하는 리포트·분석 컬럼을 Core API 엔티티로 읽을 수 있는지 확인한다.
 *
 * <p>JSONB 컬럼은 Hibernate 7 + Jackson 3로 역직렬화된다. 데이터는 AI Worker가 쓰는 것처럼 SQL로 넣는다.
 */
@IntegrationTest
class InterviewReportMappingIntegrationTest {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    InterviewReportRepository reportRepository;

    @Autowired
    InterviewQaLogRepository qaLogRepository;

    Long sessionId;

    @BeforeEach
    void setUp() {
        String email = "report_" + UUID.randomUUID() + "@example.com";
        Long userId = jdbcTemplate.queryForObject(
                "INSERT INTO users (name, email) VALUES ('테스터', ?) RETURNING idx", Long.class, email);
        sessionId = jdbcTemplate.queryForObject("""
                INSERT INTO interview_sessions (user_idx, occupation, experience, status, finished_at, completed_at)
                VALUES (?, 'ICT', 'EXPERIENCED', 'COMPLETED', NOW(), NOW()) RETURNING idx
                """, Long.class, userId);
    }

    @Test
    void 리포트의_JSONB_필드를_읽는다() {
        jdbcTemplate.update("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, 87.5,
                        '{"expertise": 90.0, "logic": 85.0, "communication": 88.0, "attitude": 87.0}'::jsonb,
                        '전반적으로 논리적입니다.',
                        '["구체적인 수치 제시", "STAR 구조"]'::jsonb,
                        '["결론이 늦음"]'::jsonb)
                """, sessionId);

        InterviewReport report = reportRepository.findBySessionId(sessionId).orElseThrow();

        assertThat(report.getTotalScore()).isEqualByComparingTo("87.5");
        assertThat(report.getCategoryScores()).isEqualTo(new CategoryScores(90.0, 85.0, 88.0, 87.0));
        assertThat(report.getOverallFeedback()).isEqualTo("전반적으로 논리적입니다.");
        assertThat(report.getStrengths()).containsExactly("구체적인 수치 제시", "STAR 구조");
        assertThat(report.getWeaknesses()).containsExactly("결론이 늦음");
        assertThat(report.getCreatedAt()).isNotNull();
    }

    @Test
    void JSONB_필드가_비어_있으면_null로_읽는다() {
        jdbcTemplate.update(
                "INSERT INTO interview_reports (session_idx, overall_feedback) VALUES (?, '총평')", sessionId);

        InterviewReport report = reportRepository.findBySessionId(sessionId).orElseThrow();

        assertThat(report.getTotalScore()).isNull();
        assertThat(report.getCategoryScores()).isNull();
        assertThat(report.getStrengths()).isNull();
        assertThat(report.getWeaknesses()).isNull();
    }

    @Test
    void 문항의_답변과_AI_분석_결과를_읽는다() {
        Long qaLogId = jdbcTemplate.queryForObject("""
                INSERT INTO interview_qa_logs
                    (session_idx, step, question_type, question_text, answer_text, answer_word_count,
                     answer_time_sec, score, ai_feedback, analysis_status)
                VALUES (?, 1, 'MAIN', '질문', '답변 내용입니다', 2, 62, 88.0, '좋은 답변입니다.', 'COMPLETED')
                RETURNING idx
                """, Long.class, sessionId);

        InterviewQaLog qaLog = qaLogRepository.findById(qaLogId).orElseThrow();

        assertThat(qaLog.getAnswerWordCount()).isEqualTo(2);
        assertThat(qaLog.getAnswerTimeSec()).isEqualTo(62);
        assertThat(qaLog.getScore()).isEqualByComparingTo(new BigDecimal("88.0"));
        assertThat(qaLog.getAiFeedback()).isEqualTo("좋은 답변입니다.");
    }

    @Test
    void 새_문항을_저장할_때_AI_분석_컬럼은_쓰지_않는다() {
        InterviewQaLog saved =
                qaLogRepository.save(InterviewQaLog.question(sessionId, 1, QuestionType.MAIN, "질문입니다", null));

        var row = jdbcTemplate.queryForMap(
                "SELECT answer_word_count, answer_time_sec, score, ai_feedback FROM interview_qa_logs WHERE idx = ?",
                saved.getId());
        assertThat(row.get("answer_word_count")).isEqualTo(0);
        assertThat(row.get("answer_time_sec")).isEqualTo(0);
        assertThat(row.get("score")).isNull();
        assertThat(row.get("ai_feedback")).isNull();
    }
}
