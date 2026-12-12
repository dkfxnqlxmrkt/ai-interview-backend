package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.interview.domain.CategoryScores;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLogRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReport;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReportRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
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

    private static final String VALID_CATEGORY_SCORES =
            "'{\"expertise\": 90.0, \"logic\": 85.0, \"communication\": 88.0, \"attitude\": 87.0}'::jsonb";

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
    void 강점_약점이_빈_배열이면_빈_목록으로_읽는다() {
        insertReport("87.5", VALID_CATEGORY_SCORES, "'[]'::jsonb", "'[]'::jsonb");

        InterviewReport report = reportRepository.findBySessionId(sessionId).orElseThrow();

        assertThat(report.getStrengths()).isEmpty();
        assertThat(report.getWeaknesses()).isEmpty();
    }

    /** 계약(get-report)은 네 필드를 non-null로 정했다. AI Worker가 null을 넣으려 하면 DB 제약(V5)이 막는다. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidReports")
    void 점수나_강약점이_계약과_다르면_리포트를_저장할_수_없다(
            String description, String totalScore, String categoryScores, String strengths, String weaknesses) {
        assertThatThrownBy(() -> insertReport(totalScore, categoryScores, strengths, weaknesses))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(reportRepository.findBySessionId(sessionId)).isEmpty();
    }

    static Stream<Arguments> invalidReports() {
        String array = "'[\"강점\"]'::jsonb";
        return Stream.of(
                Arguments.of("total_score NULL", "NULL", VALID_CATEGORY_SCORES, array, array),
                Arguments.of("category_scores NULL", "87.5", "NULL", array, array),
                Arguments.of("strengths NULL", "87.5", VALID_CATEGORY_SCORES, "NULL", array),
                Arguments.of("weaknesses NULL", "87.5", VALID_CATEGORY_SCORES, array, "NULL"),
                Arguments.of("category_scores JSON null", "87.5", "'null'::jsonb", array, array),
                Arguments.of("category_scores 배열", "87.5", "'[]'::jsonb", array, array),
                Arguments.of(
                        "category_scores 범주 누락",
                        "87.5",
                        "'{\"expertise\": 90.0, \"logic\": 85.0, \"communication\": 88.0}'::jsonb",
                        array,
                        array),
                Arguments.of(
                        "category_scores 범주 값 null",
                        "87.5",
                        "'{\"expertise\": 90.0, \"logic\": 85.0, \"communication\": 88.0, \"attitude\": null}'::jsonb",
                        array,
                        array),
                Arguments.of("strengths JSON null", "87.5", VALID_CATEGORY_SCORES, "'null'::jsonb", array),
                Arguments.of("weaknesses 객체", "87.5", VALID_CATEGORY_SCORES, array, "'{}'::jsonb"));
    }

    /** 값은 SQL 리터럴 그대로 넣는다(NULL·JSON null을 구분하려고). 테스트 상수만 넘긴다. */
    private void insertReport(String totalScore, String categoryScores, String strengths, String weaknesses) {
        jdbcTemplate.update("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, %s, %s, '총평', %s, %s)
                """.formatted(totalScore, categoryScores, strengths, weaknesses), sessionId);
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
