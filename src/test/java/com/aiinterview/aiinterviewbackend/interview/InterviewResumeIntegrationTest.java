package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewTxService;
import com.aiinterview.aiinterviewbackend.interview.domain.AnswerSubmittedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewCompletedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 중단된 면접 이어하기 (설계 문서 3-2의 2-1). 기본값({@code resume-limit: 24h}, {@code answer-time-limit: 90s})을 쓰고, 시간은 DB의
 * {@code created_at}을 과거로 옮겨 만든다. Kafka 발행은 그 유일한 출처인 도메인 이벤트로 확인한다.
 */
@IntegrationTest
@RecordApplicationEvents
class InterviewResumeIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";
    private static final String NEXT = "/ai/v1/questions/next";
    private static final Duration ONE_DAY = Duration.ofHours(24);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    InterviewTxService txService;

    @Autowired
    ApplicationEvents events;

    WireMockServer aiWorker = WireMockConfiguration.server();

    TestUser user;
    long sessionId;
    long qaLogId;

    @BeforeEach
    void setUp() throws Exception {
        aiWorker.resetAll();
        aiWorker.stubFor(WireMock.post("/ai/v1/questions/first")
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"첫 질문입니다.\"}")));
        aiWorker.stubFor(WireMock.post(NEXT)
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"다음 질문입니다.\"}")));
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        String response = mockMvc.perform(post(SESSIONS)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("occupation", "ICT", "experience", "EXPERIENCED"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode session = jsonMapper.readTree(response);
        sessionId = session.get("sessionId").asLong();
        qaLogId = session.get("question").get("qaLogId").asLong();
    }

    // ---------- 24시간 제한 ----------

    @Test
    void 시작한_지_24시간이_지난_진행_중_세션은_상세와_목록에서_ABANDONED다() throws Exception {
        ageSession(ONE_DAY);

        detail().andExpect(jsonPath("$.status").value("ABANDONED"))
                .andExpect(jsonPath("$.maxQuestions").value(5))
                .andExpect(jsonPath("$.answerRemainingSec").value(nullValue()))
                .andExpect(jsonPath("$.finishedAt").value(nullValue()));
        mockMvc.perform(authorized(get(SESSIONS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].sessionId").value(sessionId))
                .andExpect(jsonPath("$.content[0].status").value("ABANDONED"));
        assertThat(sessionRow()).containsEntry("status", "IN_PROGRESS");
    }

    @Test
    void 중단된_세션은_미답변_문항의_답변과_종료를_거절하고_아무것도_바꾸지_않는다() throws Exception {
        ageSession(ONE_DAY);

        assertRejectedWithoutChange(submitAnswerRequest());
        assertRejectedWithoutChange(finishRequest());
    }

    @Test
    void 중단된_세션은_답변한_문항이_있어도_다음_질문과_종료를_거절하고_아무것도_바꾸지_않는다() throws Exception {
        perform(submitAnswerRequest()).andExpect(status().isAccepted());
        events.clear();
        ageSession(ONE_DAY);

        assertRejectedWithoutChange(post(SESSIONS + "/{sessionId}/questions/next", sessionId));
        assertRejectedWithoutChange(finishRequest());
        mockMvc.perform(authorized(get(SESSIONS + "/{sessionId}/report", sessionId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_READY"));
    }

    @Test
    void AI_Worker를_호출하는_사이_24시간이_지나면_질문을_저장하지_않는다() throws Exception {
        perform(submitAnswerRequest()).andExpect(status().isAccepted());
        txService.prepareNextQuestion(user.id(), sessionId, 5);
        ageSession(ONE_DAY);

        assertThatThrownBy(() -> txService.appendQuestion(
                        user.id(), sessionId, 2, new GeneratedQuestion(QuestionType.MAIN, "다음 질문입니다.", null), 5))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_SESSION_STATUS));
        assertThat(qaLogRows()).hasSize(1);
    }

    @Test
    void 시작한_지_24시간_직전이면_끝까지_진행할_수_있다() throws Exception {
        ageSession(ONE_DAY.minusMinutes(1));

        detail().andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        perform(submitAnswerRequest()).andExpect(status().isAccepted());
        perform(post(SESSIONS + "/{sessionId}/questions/next", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.step").value(2));
        perform(finishRequest())
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ANALYZING"));
    }

    // ---------- 남은 답변 시간 ----------

    @Test
    void 막_출제한_문항의_남은_시간은_제한_시간에_가깝다() throws Exception {
        detail().andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.maxQuestions").value(5))
                .andExpect(jsonPath("$.answerRemainingSec").value(between(80, 90)));
    }

    @Test
    void 남은_시간은_문항을_낸_시각부터_줄어든다() throws Exception {
        ageQuestion(Duration.ofSeconds(40));

        detail().andExpect(jsonPath("$.answerRemainingSec").value(between(40, 50)));
    }

    @Test
    void 시간이_끝난_문항은_남은_시간이_0이고_답변은_받는다() throws Exception {
        ageQuestion(Duration.ofMinutes(10));

        detail().andExpect(jsonPath("$.answerRemainingSec").value(0));
        perform(submitAnswerRequest()).andExpect(status().isAccepted());
    }

    @Test
    void 마지막_문항에_답변했으면_남은_시간은_null이고_다음_질문을_받으면_새로_센다() throws Exception {
        ageQuestion(Duration.ofSeconds(60));
        perform(submitAnswerRequest()).andExpect(status().isAccepted());

        detail().andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.answerRemainingSec").value(nullValue()));

        perform(post(SESSIONS + "/{sessionId}/questions/next", sessionId)).andExpect(status().isOk());
        detail().andExpect(jsonPath("$.answerRemainingSec").value(between(80, 90)));
    }

    @Test
    void 종료된_세션은_미답변_문항이_있어도_남은_시간이_null이다() throws Exception {
        perform(finishRequest()).andExpect(status().isAccepted());

        detail().andExpect(jsonPath("$.status").value("NO_ANSWER"))
                .andExpect(jsonPath("$.maxQuestions").value(5))
                .andExpect(jsonPath("$.answerRemainingSec").value(nullValue()));
    }

    // ---------- helpers ----------

    private void assertRejectedWithoutChange(MockHttpServletRequestBuilder request) throws Exception {
        Map<String, Object> sessionBefore = sessionRow();
        List<Map<String, Object>> qaLogsBefore = qaLogRows();

        perform(request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));

        assertThat(sessionRow()).isEqualTo(sessionBefore).containsEntry("status", "IN_PROGRESS");
        assertThat(qaLogRows()).isEqualTo(qaLogsBefore);
        assertThat(events.stream(AnswerSubmittedEvent.class)).isEmpty();
        assertThat(events.stream(InterviewCompletedEvent.class)).isEmpty();
        aiWorker.verify(0, postRequestedFor(urlEqualTo(NEXT)));
    }

    private static Matcher<Integer> between(int min, int max) {
        return allOf(greaterThanOrEqualTo(min), lessThanOrEqualTo(max));
    }

    private ResultActions detail() throws Exception {
        return mockMvc.perform(authorized(get(SESSIONS + "/{sessionId}", sessionId)))
                .andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder submitAnswerRequest() {
        return post(SESSIONS + "/{sessionId}/answers", sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(
                        Map.of("qaLogId", qaLogId, "answerText", "답변입니다.", "answerTimeSec", 30)));
    }

    private MockHttpServletRequestBuilder finishRequest() {
        return post(SESSIONS + "/{sessionId}/finish", sessionId);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(authorized(request));
    }

    private MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, user.authorization());
    }

    private void ageSession(Duration age) {
        jdbcTemplate.update(
                "UPDATE interview_sessions SET created_at = ? WHERE idx = ?",
                Timestamp.valueOf(LocalDateTime.now().minus(age)),
                sessionId);
    }

    private void ageQuestion(Duration age) {
        jdbcTemplate.update(
                "UPDATE interview_qa_logs SET created_at = ? WHERE idx = ?",
                Timestamp.valueOf(LocalDateTime.now().minus(age)),
                qaLogId);
    }

    private Map<String, Object> sessionRow() {
        return jdbcTemplate.queryForMap("SELECT * FROM interview_sessions WHERE idx = ?", sessionId);
    }

    /** AI Worker가 없는 테스트라 채점으로 바뀌는 컬럼은 없다. */
    private List<Map<String, Object>> qaLogRows() {
        return jdbcTemplate.queryForList(
                "SELECT idx, step, answer_text, answer_time_sec, analysis_status FROM interview_qa_logs"
                        + " WHERE session_idx = ? ORDER BY step",
                sessionId);
    }
}
