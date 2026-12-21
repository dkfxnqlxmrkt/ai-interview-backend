package com.aiinterview.aiinterviewbackend.interview;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** 면접 이력·세션 상세·종합 리포트 조회. 분석 결과와 리포트는 AI Worker가 쓰는 것처럼 SQL로 넣는다. */
@IntegrationTest
class InterviewQueryApiIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    TestUser user;

    @BeforeEach
    void setUp() throws Exception {
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
    }

    // ---------- 목록 ----------

    @Test
    void 내_세션을_생성일_내림차순으로_점수와_문항_수와_함께_조회한다() throws Exception {
        long older = insertSession(user, "COMPLETED", "2026-12-01 10:00:05", "2026-12-01 10:30:07");
        insertQaLog(older, 1, "답변", "COMPLETED", "80.00", "피드백", null);
        insertQaLog(older, 2, null, "SKIPPED", null, null, null);
        insertReport(older);
        // 24시간이 지나면 ABANDONED로 응답하므로 최근 시각을 쓴다.
        LocalDateTime newerCreatedAt =
                LocalDateTime.now().minusHours(1).withSecond(5).withNano(0);
        long newer = insertSession(
                user, "IN_PROGRESS", Timestamp.valueOf(newerCreatedAt).toString(), null);
        insertQaLog(newer, 1, null, "PENDING", null, null, null);

        fetch(SESSIONS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].sessionId").value(contains((int) newer, (int) older)))
                .andExpect(jsonPath("$.content[0].status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.content[0].totalScore").value(nullValue()))
                .andExpect(jsonPath("$.content[0].questionCount").value(1))
                .andExpect(jsonPath("$.content[0].createdAt").value(newerCreatedAt.toString()))
                .andExpect(jsonPath("$.content[0].completedAt").value(nullValue()))
                .andExpect(jsonPath("$.content[1].occupation").value("ICT"))
                .andExpect(jsonPath("$.content[1].experience").value("EXPERIENCED"))
                .andExpect(jsonPath("$.content[1].status").value("COMPLETED"))
                .andExpect(jsonPath("$.content[1].totalScore").value(87.5))
                .andExpect(jsonPath("$.content[1].questionCount").value(2))
                .andExpect(jsonPath("$.content[1].completedAt").value("2026-12-01T10:30:07"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void 페이지_단위로_나눠_조회한다() throws Exception {
        insertSession(user, "IN_PROGRESS", "2026-12-01 10:00:00", null);
        long second = insertSession(user, "IN_PROGRESS", "2026-12-02 10:00:00", null);
        insertSession(user, "IN_PROGRESS", "2026-12-03 10:00:00", null);

        fetch(SESSIONS + "?page=1&size=1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].sessionId").value(contains((int) second)))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(3));
    }

    @Test
    void 다른_사용자의_세션은_목록에_나오지_않는다() throws Exception {
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        insertSession(other, "IN_PROGRESS", "2026-12-01 10:00:00", null);

        fetch(SESSIONS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void 마지막으로_허용되는_페이지는_빈_목록으로_조회한다() throws Exception {
        fetch(SESSIONS + "?page=21474835&size=100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"page=-1", "size=0", "size=101", "page=abc", "page=21474836&size=100"})
    void 페이지_값이_올바르지_않으면_400(String query) throws Exception {
        fetch(SESSIONS + "?" + query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void 토큰_없이_목록을_조회하면_401() throws Exception {
        mockMvc.perform(get(SESSIONS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    // ---------- 상세 ----------

    @Test
    void 분석_중인_세션은_문항별_점수와_피드백을_숨긴다() throws Exception {
        long sessionId = insertSession(user, "ANALYZING", "2026-12-03 11:20:05", null);
        jdbcTemplate.update(
                "UPDATE interview_sessions SET finished_at = '2026-12-03 11:40:05' WHERE idx = ?", sessionId);
        long qaLogId = insertQaLog(sessionId, 1, "Kafka로 처리했습니다.", "COMPLETED", "88.00", "좋은 답변", null);
        insertQaLog(sessionId, 2, null, "SKIPPED", null, null, null);

        fetch(SESSIONS + "/" + sessionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.status").value("ANALYZING"))
                .andExpect(jsonPath("$.occupation").value("ICT"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-03T11:20:05"))
                .andExpect(jsonPath("$.finishedAt").value("2026-12-03T11:40:05"))
                .andExpect(jsonPath("$.completedAt").value(nullValue()))
                .andExpect(jsonPath("$.qaLogs[*].step").value(contains(1, 2)))
                .andExpect(jsonPath("$.qaLogs[0].qaLogId").value(qaLogId))
                .andExpect(jsonPath("$.qaLogs[0].questionType").value("MAIN"))
                .andExpect(jsonPath("$.qaLogs[0].questionText").value("질문 1"))
                .andExpect(jsonPath("$.qaLogs[0].answerText").value("Kafka로 처리했습니다."))
                .andExpect(jsonPath("$.qaLogs[0].answerTimeSec").value(60))
                .andExpect(jsonPath("$.qaLogs[0].analysisStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.qaLogs[0].score").value(nullValue()))
                .andExpect(jsonPath("$.qaLogs[0].aiFeedback").value(nullValue()))
                .andExpect(jsonPath("$.qaLogs[1].answerText").value(nullValue()))
                .andExpect(jsonPath("$.qaLogs[1].analysisStatus").value("SKIPPED"));
    }

    @Test
    void 완료된_세션은_문항별_점수와_피드백을_보여준다() throws Exception {
        long sessionId = insertSession(user, "COMPLETED", "2026-12-03 11:20:05", "2026-12-03 11:40:08");
        insertQaLog(sessionId, 1, "답변", "COMPLETED", "88.00", "좋은 답변", null);

        fetch(SESSIONS + "/" + sessionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedAt").value("2026-12-03T11:40:08"))
                .andExpect(jsonPath("$.qaLogs[0].score").value(88.0))
                .andExpect(jsonPath("$.qaLogs[0].aiFeedback").value("좋은 답변"));
    }

    @Test
    void 다른_사용자의_세션_상세는_404() throws Exception {
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        long sessionId = insertSession(other, "IN_PROGRESS", "2026-12-01 10:00:00", null);

        fetch(SESSIONS + "/" + sessionId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void 없는_세션_상세는_404() throws Exception {
        fetch(SESSIONS + "/" + Long.MAX_VALUE)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    // ---------- 리포트 ----------

    @Test
    void 종합_리포트와_문항별_피드백_모범_답안_요약을_조회한다() throws Exception {
        long sessionId = insertSession(user, "COMPLETED", "2026-12-03 11:20:05", "2026-12-03 11:40:08");
        long knowledgeId = insertKnowledge("병목 지점을 수치로 설명한다.");
        insertQaLog(sessionId, 1, "Kafka로 처리했습니다.", "COMPLETED", "88.00", "구체적입니다.", knowledgeId);
        insertQaLog(sessionId, 2, "", "COMPLETED", "40.00", "답변이 없습니다.", null);
        insertQaLog(sessionId, 3, null, "SKIPPED", null, null, knowledgeId);
        long reportId = insertReport(sessionId);

        fetch(SESSIONS + "/" + sessionId + "/report")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reportId").value(reportId))
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.totalScore").value(87.5))
                .andExpect(jsonPath("$.categoryScores.expertise").value(90.0))
                .andExpect(jsonPath("$.categoryScores.logic").value(85.0))
                .andExpect(jsonPath("$.categoryScores.communication").value(88.0))
                .andExpect(jsonPath("$.categoryScores.attitude").value(87.0))
                .andExpect(jsonPath("$.overallFeedback").value("전반적으로 논리적입니다."))
                .andExpect(jsonPath("$.strengths").value(contains("구체적인 수치 제시", "STAR 구조")))
                .andExpect(jsonPath("$.weaknesses").value(contains("결론이 늦음")))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.items[*].step").value(contains(1, 2, 3)))
                .andExpect(jsonPath("$.items[0].questionType").value("MAIN"))
                .andExpect(jsonPath("$.items[0].questionText").value("질문 1"))
                .andExpect(jsonPath("$.items[0].answerText").value("Kafka로 처리했습니다."))
                .andExpect(jsonPath("$.items[0].analysisStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.items[0].score").value(88.0))
                .andExpect(jsonPath("$.items[0].aiFeedback").value("구체적입니다."))
                .andExpect(jsonPath("$.items[0].idealAnswerSummary").value("병목 지점을 수치로 설명한다."))
                .andExpect(jsonPath("$.items[1].answerText").value(""))
                .andExpect(jsonPath("$.items[1].idealAnswerSummary").value(nullValue()))
                .andExpect(jsonPath("$.items[2].analysisStatus").value("SKIPPED"))
                .andExpect(jsonPath("$.items[2].answerText").value(nullValue()))
                .andExpect(jsonPath("$.items[2].score").value(nullValue()))
                .andExpect(jsonPath("$.items[2].aiFeedback").value(nullValue()))
                .andExpect(jsonPath("$.items[2].idealAnswerSummary").value("병목 지점을 수치로 설명한다."));
    }

    @Test
    void 지식_데이터가_재적재돼_사라졌으면_모범_답안_요약은_null이다() throws Exception {
        long sessionId = insertSession(user, "COMPLETED", "2026-12-03 11:20:05", "2026-12-03 11:40:08");
        insertQaLog(sessionId, 1, "답변", "COMPLETED", "70.00", "피드백", Long.MAX_VALUE);
        insertReport(sessionId);

        fetch(SESSIONS + "/" + sessionId + "/report")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].idealAnswerSummary").value(nullValue()));
    }

    @ParameterizedTest
    @CsvSource({"IN_PROGRESS", "ANALYZING", "FAILED"})
    void 리포트가_없으면_409(String sessionStatus) throws Exception {
        long sessionId = insertSession(user, sessionStatus, "2026-12-03 11:20:05", null);

        fetch(SESSIONS + "/" + sessionId + "/report")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_READY"));
    }

    @Test
    void 다른_사용자의_리포트는_404() throws Exception {
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        long sessionId = insertSession(other, "COMPLETED", "2026-12-03 11:20:05", "2026-12-03 11:40:08");
        insertReport(sessionId);

        fetch(SESSIONS + "/" + sessionId + "/report")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    // ---------- helpers ----------

    private ResultActions fetch(String url) throws Exception {
        return mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, user.authorization()));
    }

    private long insertSession(TestUser owner, String sessionStatus, String createdAt, String completedAt) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO interview_sessions (user_idx, occupation, experience, status, created_at, completed_at)
                VALUES (?, 'ICT', 'EXPERIENCED', ?, ?, ?) RETURNING idx
                """,
                Long.class,
                owner.id(),
                sessionStatus,
                Timestamp.valueOf(createdAt),
                completedAt == null ? null : Timestamp.valueOf(completedAt));
    }

    private long insertQaLog(
            long sessionId,
            int step,
            String answerText,
            String analysisStatus,
            String score,
            String aiFeedback,
            Long knowledgeId) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO interview_qa_logs
                    (session_idx, step, question_type, question_text, answer_text, answer_time_sec,
                     analysis_status, score, ai_feedback, knowledge_idx)
                VALUES (?, ?, 'MAIN', ?, ?, ?, ?, ?::numeric, ?, ?) RETURNING idx
                """,
                Long.class,
                sessionId,
                step,
                "질문 " + step,
                answerText,
                answerText == null ? 0 : 60,
                analysisStatus,
                score,
                aiFeedback,
                knowledgeId);
    }

    private long insertReport(long sessionId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, 87.5,
                        '{"expertise": 90.0, "logic": 85.0, "communication": 88.0, "attitude": 87.0}'::jsonb,
                        '전반적으로 논리적입니다.',
                        '["구체적인 수치 제시", "STAR 구조"]'::jsonb,
                        '["결론이 늦음"]'::jsonb)
                RETURNING idx
                """, Long.class, sessionId);
    }

    private long insertKnowledge(String answerSummary) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO interview_knowledge
                    (occupation, experience, question_text, ideal_answer, answer_summary, embedding)
                VALUES ('ICT', 'EXPERIENCED', '질문', '모범 답안', ?, array_fill(0, ARRAY[768])::vector)
                RETURNING idx
                """, Long.class, answerSummary);
    }
}
