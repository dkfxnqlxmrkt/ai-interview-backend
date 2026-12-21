package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewCompletedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 면접 종료 API. 상태별 처리는 설계 문서 3-3의 4-3, 재발행 간격은 기본값({@code app.interview.reanalysis-interval: 1m})을 쓴다. */
@IntegrationTest
@RecordApplicationEvents
class InterviewFinishApiIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ApplicationEvents events;

    WireMockServer aiWorker = WireMockConfiguration.server();

    TestUser user;
    long sessionId;
    long firstQaLogId;

    @BeforeEach
    void setUp() throws Exception {
        aiWorker.resetAll();
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        JsonNode session = startSession();
        sessionId = session.get("sessionId").asLong();
        firstQaLogId = session.get("question").get("qaLogId").asLong();
    }

    // ---------- IN_PROGRESS ----------

    @Test
    void 진행_중인_세션을_종료하면_미답변_문항을_제외하고_분석을_요청한다() throws Exception {
        submitAnswer(firstQaLogId, "첫 번째 답변");
        long secondQaLogId = insertUnansweredQuestion(2);
        LocalDateTime before = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        finish(sessionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.status").value("ANALYZING"));

        assertThat(sessionStatus()).isEqualTo("ANALYZING");
        assertThat(finishedAt()).isAfterOrEqualTo(before);
        assertThat(analysisStatus(firstQaLogId)).isEqualTo("PENDING");
        assertThat(analysisStatus(secondQaLogId)).isEqualTo("SKIPPED");
        assertThat(events.stream(InterviewCompletedEvent.class))
                .containsExactly(
                        new InterviewCompletedEvent(sessionId, user.id(), Occupation.ICT, Experience.EXPERIENCED, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " \t\n"})
    void 일부_답변만_비어_있으면_빈_답변도_분석_대상에_포함한다(String blankAnswer) throws Exception {
        submitAnswer(firstQaLogId, blankAnswer);
        long secondQaLogId = insertUnansweredQuestion(2);
        submitAnswer(secondQaLogId, "두 번째 답변");

        finish(sessionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ANALYZING"));

        assertThat(analysisStatus(firstQaLogId)).isEqualTo("PENDING");
        assertThat(events.stream(InterviewCompletedEvent.class))
                .singleElement()
                .extracting(InterviewCompletedEvent::totalQuestions)
                .isEqualTo(2);
    }

    // ---------- NO_ANSWER ----------

    @Test
    void 답변이_하나도_없으면_분석_없이_NO_ANSWER로_끝낸다() throws Exception {
        assertFinishedWithoutAnswer();

        assertThat(analysisStatus(firstQaLogId)).isEqualTo("SKIPPED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", " \t\r\n"})
    void 제출한_답변이_모두_비어_있으면_분석_없이_NO_ANSWER로_끝낸다(String blankAnswer) throws Exception {
        submitAnswer(firstQaLogId, blankAnswer);
        long secondQaLogId = insertUnansweredQuestion(2);

        assertFinishedWithoutAnswer();

        assertThat(analysisStatus(firstQaLogId)).isEqualTo("PENDING");
        assertThat(analysisStatus(secondQaLogId)).isEqualTo("SKIPPED");
    }

    @Test
    void NO_ANSWER는_최종_상태라_재종료_답변_다음_질문_리포트_조회가_모두_409() throws Exception {
        finish(sessionId).andExpect(status().isAccepted());
        LocalDateTime firstFinishedAt = finishedAt();

        finish(sessionId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
        submitAnswerRequest(firstQaLogId, "늦은 답변")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
        mockMvc.perform(post(SESSIONS + "/{sessionId}/questions/next", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
        mockMvc.perform(get(SESSIONS + "/{sessionId}/report", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_READY"));

        assertThat(sessionStatus()).isEqualTo("NO_ANSWER");
        assertThat(finishedAt()).isEqualTo(firstFinishedAt);
        assertThat(events.stream(InterviewCompletedEvent.class)).isEmpty();
    }

    @Test
    void 종료한_뒤에는_답변을_제출할_수_없다() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        long secondQaLogId = insertUnansweredQuestion(2);
        finish(sessionId).andExpect(status().isAccepted());

        submitAnswerRequest(secondQaLogId, "늦은 답변")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
        assertThat(analysisStatus(secondQaLogId)).isEqualTo("SKIPPED");
    }

    // ---------- ANALYZING ----------

    @Test
    void 분석_중_재발행_간격_전에_다시_종료하면_아무것도_하지_않고_202() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        finish(sessionId).andExpect(status().isAccepted());
        LocalDateTime firstFinishedAt = finishedAt();
        events.clear();

        finish(sessionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ANALYZING"));

        assertThat(finishedAt()).isEqualTo(firstFinishedAt);
        assertThat(events.stream(InterviewCompletedEvent.class)).isEmpty();
    }

    @Test
    void 분석_중_재발행_간격이_지나면_종료_시각을_갱신해_다시_발행한다() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        finish(sessionId).andExpect(status().isAccepted());
        LocalDateTime twoMinutesAgo = setFinishedAt(LocalDateTime.now().minusMinutes(2));
        events.clear();

        finish(sessionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ANALYZING"));

        assertThat(sessionStatus()).isEqualTo("ANALYZING");
        assertThat(finishedAt()).isAfter(twoMinutesAgo.plusMinutes(1));
        assertThat(events.stream(InterviewCompletedEvent.class))
                .containsExactly(
                        new InterviewCompletedEvent(sessionId, user.id(), Occupation.ICT, Experience.EXPERIENCED, 1));
    }

    @Test
    void 재발행한_직후에_다시_종료하면_발행하지_않는다() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        finish(sessionId).andExpect(status().isAccepted());
        setFinishedAt(LocalDateTime.now().minusMinutes(2));
        finish(sessionId).andExpect(status().isAccepted());
        events.clear();

        finish(sessionId).andExpect(status().isAccepted());
        finish(sessionId).andExpect(status().isAccepted());

        assertThat(events.stream(InterviewCompletedEvent.class)).isEmpty();
    }

    // ---------- FAILED / COMPLETED ----------

    @Test
    void 실패한_세션을_종료하면_분석_중으로_바꾸고_종료_시각을_갱신해_재발행한다() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        finish(sessionId).andExpect(status().isAccepted());
        LocalDateTime oldFinishedAt = setFinishedAt(LocalDateTime.now().minusMinutes(15));
        jdbcTemplate.update("UPDATE interview_sessions SET status = 'FAILED' WHERE idx = ?", sessionId);
        events.clear();

        finish(sessionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ANALYZING"));

        assertThat(sessionStatus()).isEqualTo("ANALYZING");
        assertThat(finishedAt()).isAfter(oldFinishedAt.plusMinutes(10));
        assertThat(events.stream(InterviewCompletedEvent.class)).hasSize(1);
    }

    @Test
    void 완료된_세션이면_409() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        jdbcTemplate.update(
                "UPDATE interview_sessions SET status = 'COMPLETED', completed_at = NOW() WHERE idx = ?", sessionId);

        finish(sessionId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
        assertThat(sessionStatus()).isEqualTo("COMPLETED");
        assertThat(events.stream(InterviewCompletedEvent.class)).isEmpty();
    }

    // ---------- 인증·소유권 ----------

    @Test
    void 토큰_없이_종료하면_401() throws Exception {
        mockMvc.perform(post(SESSIONS + "/{sessionId}/finish", sessionId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void 다른_사용자의_세션이면_404() throws Exception {
        submitAnswer(firstQaLogId, "답변");
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);

        mockMvc.perform(post(SESSIONS + "/{sessionId}/finish", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, other.authorization()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        assertThat(sessionStatus()).isEqualTo("IN_PROGRESS");
    }

    @Test
    void 없는_세션이면_404() throws Exception {
        finish(Long.MAX_VALUE)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    // ---------- helpers ----------

    private void assertFinishedWithoutAnswer() throws Exception {
        LocalDateTime before = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        finish(sessionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.status").value("NO_ANSWER"));

        assertThat(sessionStatus()).isEqualTo("NO_ANSWER");
        assertThat(finishedAt()).isAfterOrEqualTo(before);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT completed_at FROM interview_sessions WHERE idx = ?", Timestamp.class, sessionId))
                .isNull();
        assertThat(events.stream(InterviewCompletedEvent.class)).isEmpty();
    }

    private JsonNode startSession() throws Exception {
        aiWorker.stubFor(WireMock.post("/ai/v1/questions/first")
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"첫 질문입니다.\"}")));
        String response = mockMvc.perform(post(SESSIONS)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("occupation", "ICT", "experience", "EXPERIENCED"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(response);
    }

    /** 다음 질문 API(AI Worker 호출)를 거치지 않고 미답변 문항을 추가한다. */
    private long insertUnansweredQuestion(int step) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO interview_qa_logs (session_idx, step, question_type, question_text)"
                        + " VALUES (?, ?, 'MAIN', '다음 질문') RETURNING idx",
                Long.class,
                sessionId,
                step);
    }

    private void submitAnswer(long qaLogId, String answerText) throws Exception {
        submitAnswerRequest(qaLogId, answerText).andExpect(status().isAccepted());
    }

    private ResultActions submitAnswerRequest(long qaLogId, String answerText) throws Exception {
        return mockMvc.perform(post(SESSIONS + "/{sessionId}/answers", sessionId)
                .header(HttpHeaders.AUTHORIZATION, user.authorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(
                        Map.of("qaLogId", qaLogId, "answerText", answerText, "answerTimeSec", 30))));
    }

    private ResultActions finish(long targetSessionId) throws Exception {
        return mockMvc.perform(post(SESSIONS + "/{sessionId}/finish", targetSessionId)
                .header(HttpHeaders.AUTHORIZATION, user.authorization()));
    }

    /** @return 저장한 값 (DB 정밀도에 맞춰 마이크로초로 자른 값) */
    private LocalDateTime setFinishedAt(LocalDateTime finishedAt) {
        LocalDateTime value = finishedAt.truncatedTo(ChronoUnit.MICROS);
        jdbcTemplate.update(
                "UPDATE interview_sessions SET finished_at = ? WHERE idx = ?", Timestamp.valueOf(value), sessionId);
        return value;
    }

    private String sessionStatus() {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM interview_sessions WHERE idx = ?", String.class, sessionId);
    }

    private LocalDateTime finishedAt() {
        Timestamp value = jdbcTemplate.queryForObject(
                "SELECT finished_at FROM interview_sessions WHERE idx = ?", Timestamp.class, sessionId);
        return value == null ? null : value.toLocalDateTime();
    }

    private String analysisStatus(long qaLogId) {
        return jdbcTemplate.queryForObject(
                "SELECT analysis_status FROM interview_qa_logs WHERE idx = ?", String.class, qaLogId);
    }
}
