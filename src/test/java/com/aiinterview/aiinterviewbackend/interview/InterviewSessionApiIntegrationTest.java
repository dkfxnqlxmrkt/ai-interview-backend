package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class InterviewSessionApiIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";
    private static final String FIRST_QUESTION = "/ai/v1/questions/first";
    private static final String NEXT_QUESTION = "/ai/v1/questions/next";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    WireMockServer aiWorker = WireMockConfiguration.server();

    TestUser user;

    @BeforeEach
    void setUp() throws Exception {
        aiWorker.resetAll();
        user = TestUsers.login();
    }

    // ---------- 세션 생성 ----------

    @Test
    void 세션을_만들고_첫_질문을_반환한다() throws Exception {
        stubFirstQuestion();

        mockMvc.perform(post(SESSIONS)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .header("X-Trace-Id", "trace-create-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT", "experience", "EXPERIENCED"))))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, endsWith(SESSIONS + "/" + latestSessionId())))
                .andExpect(jsonPath("$.sessionId").value(latestSessionId()))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.occupation").value("ICT"))
                .andExpect(jsonPath("$.experience").value("EXPERIENCED"))
                .andExpect(jsonPath("$.maxQuestions").value(5))
                .andExpect(jsonPath("$.question.qaLogId").isNumber())
                .andExpect(jsonPath("$.question.step").value(1))
                .andExpect(jsonPath("$.question.questionType").value("MAIN"))
                .andExpect(jsonPath("$.question.questionText").value("대용량 트래픽을 처리했던 경험을 말씀해 주세요."));

        aiWorker.verify(postRequestedFor(urlEqualTo(FIRST_QUESTION))
                .withHeader("X-Trace-Id", equalTo("trace-create-1"))
                .withRequestBody(equalToJson(
                        "{\"occupation\": \"ICT\", \"experience\": \"EXPERIENCED\", \"previousQuestions\": []}")));
        Map<String, Object> qaLog = jdbcTemplate.queryForMap(
                "SELECT step, question_type, knowledge_idx, ideal_answer_summary, analysis_status, answer_text"
                        + " FROM interview_qa_logs WHERE session_idx = ?",
                latestSessionId());
        assertThat(qaLog)
                .containsEntry("step", 1)
                .containsEntry("question_type", "MAIN")
                .containsEntry("knowledge_idx", 8812L)
                .containsEntry("ideal_answer_summary", "병목 지점을 수치로 설명한다.")
                .containsEntry("analysis_status", "PENDING")
                .containsEntry("answer_text", null);
    }

    @Test
    void 허용되지_않은_직군_코드면_400() throws Exception {
        createSession(Map.of("occupation", "DEV", "experience", "NEW"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        aiWorker.verify(0, postRequestedFor(urlEqualTo(FIRST_QUESTION)));
    }

    @Test
    void 경력_구분이_없으면_400() throws Exception {
        createSession(Map.of("occupation", "ICT"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("experience"))
                .andExpect(jsonPath("$.fieldErrors[0].message").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors[0].reason").doesNotExist());
    }

    @Test
    void 토큰_없이_세션을_만들면_401() throws Exception {
        mockMvc.perform(post(SESSIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT", "experience", "NEW"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void AI_Worker가_오류를_응답하면_503이고_세션을_저장하지_않는다() throws Exception {
        aiWorker.stubFor(WireMock.post(FIRST_QUESTION).willReturn(aResponse().withStatus(500)));

        createSession(Map.of("occupation", "ICT", "experience", "NEW"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_WORKER_UNAVAILABLE"));
        assertThat(sessionCount()).isZero();
    }

    @Test
    void AI_Worker_응답이_지연되면_504이고_세션을_저장하지_않는다() throws Exception {
        aiWorker.stubFor(WireMock.post(FIRST_QUESTION).willReturn(okJson("{}").withFixedDelay(1500)));

        createSession(Map.of("occupation", "ICT", "experience", "NEW"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("AI_WORKER_TIMEOUT"));
        assertThat(sessionCount()).isZero();
    }

    // ---------- 다음 질문 ----------

    @Test
    void 이전_문답을_보내고_다음_질문을_저장한다() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "Kafka로 비동기 처리했습니다.");
        aiWorker.stubFor(WireMock.post(NEXT_QUESTION).willReturn(okJson("""
                        {"questionType": "FOLLOW_UP", "questionText": "그때 병목의 원인은 무엇이었나요?", "knowledgeId": 8812,
                         "idealAnswerSummary": "원인을 지표로 좁혀 간다."}
                        """)));

        nextQuestion(sessionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qaLogId").isNumber())
                .andExpect(jsonPath("$.step").value(2))
                .andExpect(jsonPath("$.questionType").value("FOLLOW_UP"))
                .andExpect(jsonPath("$.questionText").value("그때 병목의 원인은 무엇이었나요?"));

        aiWorker.verify(
                postRequestedFor(urlEqualTo(NEXT_QUESTION)).withRequestBody(equalToJson("""
                        {
                          "sessionId": %d,
                          "occupation": "ICT",
                          "experience": "EXPERIENCED",
                          "nextStep": 2,
                          "maxQuestions": 5,
                          "qaHistory": [
                            {"step": 1, "questionType": "MAIN", "questionText": "대용량 트래픽을 처리했던 경험을 말씀해 주세요.",
                             "answerText": "Kafka로 비동기 처리했습니다."}
                          ],
                          "previousQuestions": []
                        }
                        """.formatted(sessionId))));
        assertThat(idealAnswerSummaries(sessionId)).containsExactly("병목 지점을 수치로 설명한다.", "원인을 지표로 좁혀 간다.");
    }

    /** 필드가 없는 응답은 모범 답안 요약을 보내기 전 버전의 AI Worker가 보낸다. */
    @ParameterizedTest
    @ValueSource(strings = {"", ", \"idealAnswerSummary\": null"})
    void 모범_답안_요약이_null이거나_필드가_없으면_null로_저장한다(String summaryField) throws Exception {
        String question =
                "{\"questionType\": \"MAIN\", \"questionText\": \"질문입니다.\", \"knowledgeId\": 8812" + summaryField + "}";
        aiWorker.stubFor(WireMock.post(FIRST_QUESTION).willReturn(okJson(question)));
        aiWorker.stubFor(WireMock.post(NEXT_QUESTION).willReturn(okJson(question)));

        createSession(Map.of("occupation", "ICT", "experience", "NEW")).andExpect(status().isCreated());
        long sessionId = latestSessionId();
        answer(sessionId, 1, "답변입니다.");
        nextQuestion(sessionId).andExpect(status().isOk());

        assertThat(idealAnswerSummaries(sessionId)).containsExactly(null, null);
    }

    @Test
    void 무응답도_답변으로_보고_빈_문자열로_전달한다() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "");
        stubNextQuestion();

        nextQuestion(sessionId).andExpect(status().isOk());

        aiWorker.verify(postRequestedFor(urlEqualTo(NEXT_QUESTION))
                .withRequestBody(equalToJson("{\"qaHistory\": [{\"answerText\": \"\"}]}", true, true)));
    }

    @Test
    void 직전_문항에_답변하지_않았으면_409() throws Exception {
        long sessionId = startSession();

        nextQuestion(sessionId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PREVIOUS_ANSWER_REQUIRED"));
        aiWorker.verify(0, postRequestedFor(urlEqualTo(NEXT_QUESTION)));
    }

    @Test
    void 최대_문항_수에_도달하면_409() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        for (int step = 2; step <= 5; step++) {
            jdbcTemplate.update(
                    "INSERT INTO interview_qa_logs (session_idx, step, question_type, question_text, answer_text)"
                            + " VALUES (?, ?, 'MAIN', '질문', '답변')",
                    sessionId,
                    step);
        }

        nextQuestion(sessionId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QUESTION_LIMIT_REACHED"));
        aiWorker.verify(0, postRequestedFor(urlEqualTo(NEXT_QUESTION)));
    }

    @Test
    void 진행_중이_아닌_세션이면_409() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        jdbcTemplate.update("UPDATE interview_sessions SET status = 'ANALYZING' WHERE idx = ?", sessionId);

        nextQuestion(sessionId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
    }

    @Test
    void 다른_사용자의_세션이면_404() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        TestUser other = TestUsers.login();

        mockMvc.perform(post(SESSIONS + "/{sessionId}/questions/next", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, other.authorization()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void 없는_세션이면_404() throws Exception {
        nextQuestion(Long.MAX_VALUE)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void 다음_질문_중_AI_Worker가_실패하면_503이고_문항을_저장하지_않는다() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        aiWorker.stubFor(WireMock.post(NEXT_QUESTION).willReturn(aResponse().withStatus(503)));

        nextQuestion(sessionId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_WORKER_UNAVAILABLE"));
        assertThat(qaLogCount(sessionId)).isEqualTo(1);
    }

    @Test
    void 다음_질문_중_AI_Worker_응답이_지연되면_504이고_문항을_저장하지_않는다() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        aiWorker.stubFor(WireMock.post(NEXT_QUESTION).willReturn(okJson("{}").withFixedDelay(1500)));

        nextQuestion(sessionId)
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("AI_WORKER_TIMEOUT"));
        assertThat(qaLogCount(sessionId)).isEqualTo(1);
    }

    @Test
    void 같은_세션에_다음_질문을_동시에_요청하면_하나만_저장하고_나머지는_409() throws Exception {
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        // AI 응답을 늦춰 두 요청이 모두 검증을 통과한 뒤 저장 단계에서 겹치게 한다.
        aiWorker.stubFor(WireMock.post(NEXT_QUESTION)
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"다음 질문입니다.\"}")
                        .withFixedDelay(500)));

        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> request = () -> {
            start.await();
            return nextQuestion(sessionId).andReturn().getResponse().getStatus();
        };
        List<Integer> statuses;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = List.of(executor.submit(request), executor.submit(request));
            start.countDown();
            statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(10, TimeUnit.SECONDS));
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        aiWorker.verify(2, postRequestedFor(urlEqualTo(NEXT_QUESTION)));
        assertThat(qaLogCount(sessionId)).isEqualTo(2);
        Integer step2Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_qa_logs WHERE session_idx = ? AND step = 2", Integer.class, sessionId);
        assertThat(step2Count).isEqualTo(1);
    }

    // ---------- 지난 본질문 ----------

    @Test
    void 첫_질문_요청에_지난_본질문을_중복_없이_최근_순서로_보낸다() throws Exception {
        insertPreviousQuestions();
        stubFirstQuestion();

        createSession(Map.of("occupation", "ICT", "experience", "EXPERIENCED")).andExpect(status().isCreated());

        assertThat(sentPreviousQuestions(FIRST_QUESTION)).containsExactly("중복 질문", "최근 질문", "오래된 질문");
    }

    @Test
    void 다음_질문_요청의_지난_본질문에는_현재_세션_문항을_넣지_않는다() throws Exception {
        insertPreviousQuestions();
        long sessionId = startSession();
        answer(sessionId, 1, "답변");
        stubNextQuestion();

        nextQuestion(sessionId).andExpect(status().isOk());

        assertThat(sentPreviousQuestions(NEXT_QUESTION)).containsExactly("중복 질문", "최근 질문", "오래된 질문");
    }

    // ---------- helpers ----------

    /** 보내야 할 질문은 "중복 질문"(2번 출제), "최근 질문", "오래된 질문"이고 나머지는 빠져야 한다. */
    private void insertPreviousQuestions() throws Exception {
        TestUser other = TestUsers.login();
        // 삽입 순서(idx)와 출제 시각 순서를 다르게 해 시각 기준 정렬을 확인한다.
        long latest = insertSession(user, "ICT", "EXPERIENCED", "NO_ANSWER");
        insertQuestion(latest, 1, "MAIN", "중복 질문", 1);
        insertQuestion(latest, 2, "FOLLOW_UP", "꼬리 질문", 1);
        long middle = insertSession(user, "ICT", "EXPERIENCED", "IN_PROGRESS");
        insertQuestion(middle, 1, "MAIN", "최근 질문", 2);
        long oldest = insertSession(user, "ICT", "EXPERIENCED", "COMPLETED");
        insertQuestion(oldest, 1, "MAIN", "중복 질문", 4);
        insertQuestion(oldest, 2, "MAIN", "오래된 질문", 3);
        insertQuestion(insertSession(user, "RND", "EXPERIENCED", "COMPLETED"), 1, "MAIN", "다른 직군 질문", 1);
        insertQuestion(insertSession(user, "ICT", "NEW", "COMPLETED"), 1, "MAIN", "다른 경력 질문", 1);
        insertQuestion(insertSession(other, "ICT", "EXPERIENCED", "COMPLETED"), 1, "MAIN", "다른 사용자 질문", 1);
    }

    private long insertSession(TestUser owner, String occupation, String experience, String status) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO interview_sessions (user_idx, occupation, experience, status) VALUES (?, ?, ?, ?)"
                        + " RETURNING idx",
                Long.class,
                owner.id(),
                occupation,
                experience,
                status);
    }

    private void insertQuestion(long sessionId, int step, String type, String text, int daysAgo) {
        jdbcTemplate.update(
                "INSERT INTO interview_qa_logs (session_idx, step, question_type, question_text, created_at)"
                        + " VALUES (?, ?, ?, ?, NOW() - make_interval(days => ?))",
                sessionId,
                step,
                type,
                text,
                daysAgo);
    }

    private List<String> sentPreviousQuestions(String path) {
        String body =
                aiWorker.findAll(postRequestedFor(urlEqualTo(path))).getFirst().getBodyAsString();
        return jsonMapper
                .readTree(body)
                .get("previousQuestions")
                .valueStream()
                .map(JsonNode::asString)
                .toList();
    }

    private void stubFirstQuestion() {
        aiWorker.stubFor(WireMock.post(FIRST_QUESTION).willReturn(okJson("""
                        {"questionType": "MAIN", "questionText": "대용량 트래픽을 처리했던 경험을 말씀해 주세요.", "knowledgeId": 8812,
                         "idealAnswerSummary": "병목 지점을 수치로 설명한다."}
                        """)));
    }

    private void stubNextQuestion() {
        aiWorker.stubFor(WireMock.post(NEXT_QUESTION)
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"다음 질문입니다.\"}")));
    }

    private long startSession() throws Exception {
        stubFirstQuestion();
        String body = createSession(Map.of("occupation", "ICT", "experience", "EXPERIENCED"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(body).get("sessionId").asLong();
    }

    private List<String> idealAnswerSummaries(long sessionId) {
        return jdbcTemplate.queryForList(
                "SELECT ideal_answer_summary FROM interview_qa_logs WHERE session_idx = ? ORDER BY step",
                String.class,
                sessionId);
    }

    /** 다음 질문 검증만 보기 위해 답변 제출 API를 거치지 않고 DB에 직접 기록한다. */
    private void answer(long sessionId, int step, String answerText) {
        jdbcTemplate.update(
                "UPDATE interview_qa_logs SET answer_text = ? WHERE session_idx = ? AND step = ?",
                answerText,
                sessionId,
                step);
    }

    private ResultActions createSession(Map<String, String> request) throws Exception {
        return mockMvc.perform(post(SESSIONS)
                .header(HttpHeaders.AUTHORIZATION, user.authorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(request)));
    }

    private ResultActions nextQuestion(long sessionId) throws Exception {
        return mockMvc.perform(post(SESSIONS + "/{sessionId}/questions/next", sessionId)
                .header(HttpHeaders.AUTHORIZATION, user.authorization()));
    }

    private Long latestSessionId() {
        return jdbcTemplate.queryForObject(
                "SELECT MAX(idx) FROM interview_sessions WHERE user_idx = ?", Long.class, user.id());
    }

    private int sessionCount() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_sessions WHERE user_idx = ?", Integer.class, user.id());
    }

    private int qaLogCount(long sessionId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_qa_logs WHERE session_idx = ?", Integer.class, sessionId);
    }

    private String json(Object value) {
        return jsonMapper.writeValueAsString(value);
    }
}
