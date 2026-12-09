package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.interview.domain.AnswerSubmittedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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

@IntegrationTest
@RecordApplicationEvents
class InterviewAnswerApiIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";
    private static final String QUESTION_TEXT = "대용량 트래픽을 처리했던 경험을 말씀해 주세요.";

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
    long qaLogId;

    @BeforeEach
    void setUp() throws Exception {
        aiWorker.resetAll();
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        JsonNode session = startSession(user);
        sessionId = session.get("sessionId").asLong();
        qaLogId = session.get("question").get("qaLogId").asLong();
    }

    @Test
    void 답변을_저장하고_202를_반환한다() throws Exception {
        submit(sessionId, body(qaLogId, "Kafka로 비동기 처리했습니다.", 62))
                .andExpect(status().isAccepted())
                .andExpect(content().string(""));

        Map<String, Object> row = qaLogRow(qaLogId);
        assertThat(row)
                .containsEntry("answer_text", "Kafka로 비동기 처리했습니다.")
                .containsEntry("answer_word_count", 3)
                .containsEntry("answer_time_sec", 62)
                .containsEntry("analysis_status", "PENDING");
        assertThat(events.stream(AnswerSubmittedEvent.class))
                .containsExactly(new AnswerSubmittedEvent(
                        sessionId,
                        user.id(),
                        qaLogId,
                        1,
                        Occupation.ICT,
                        Experience.EXPERIENCED,
                        QUESTION_TEXT,
                        "Kafka로 비동기 처리했습니다."));
    }

    @Test
    void 빈_문자열은_무응답으로_저장한다() throws Exception {
        submit(sessionId, body(qaLogId, "", 120)).andExpect(status().isAccepted());

        assertThat(qaLogRow(qaLogId))
                .containsEntry("answer_text", "")
                .containsEntry("answer_word_count", 0)
                .containsEntry("answer_time_sec", 120);
        assertThat(events.stream(AnswerSubmittedEvent.class)).hasSize(1);
    }

    @Test
    void 답변이_5000자면_저장한다() throws Exception {
        submit(sessionId, body(qaLogId, "가".repeat(5000), 0)).andExpect(status().isAccepted());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRequests")
    void 요청_값이_올바르지_않으면_400(String description, String field, Map<String, Object> overrides) throws Exception {
        Map<String, Object> request = new HashMap<>(body(qaLogId, "답변", 30));
        request.putAll(overrides);
        request.values().removeIf(value -> value == NULL);

        submit(sessionId, request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(field));
        assertThat(qaLogRow(qaLogId)).containsEntry("answer_text", null);
        assertThat(events.stream(AnswerSubmittedEvent.class)).isEmpty();
    }

    /** 요청 본문에서 필드를 빼기 위한 표시 */
    private static final Object NULL = new Object();

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("qaLogId 누락", "qaLogId", Map.of("qaLogId", NULL)),
                Arguments.of("answerText 누락", "answerText", Map.of("answerText", NULL)),
                Arguments.of("answerText 5001자", "answerText", Map.of("answerText", "가".repeat(5001))),
                Arguments.of("answerTimeSec 누락", "answerTimeSec", Map.of("answerTimeSec", NULL)),
                Arguments.of("answerTimeSec 음수", "answerTimeSec", Map.of("answerTimeSec", -1)),
                Arguments.of("answerTimeSec 121초", "answerTimeSec", Map.of("answerTimeSec", 121)));
    }

    @Test
    void 토큰_없이_제출하면_401() throws Exception {
        mockMvc.perform(post(SESSIONS + "/{sessionId}/answers", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(body(qaLogId, "답변", 30))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void 다른_사용자의_세션이면_404() throws Exception {
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);

        submit(other, sessionId, body(qaLogId, "답변", 30))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        assertThat(qaLogRow(qaLogId)).containsEntry("answer_text", null);
    }

    @Test
    void 다른_세션의_문항이면_404() throws Exception {
        long otherQaLogId = startSession(user).get("question").get("qaLogId").asLong();

        submit(sessionId, body(otherQaLogId, "답변", 30))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("QA_LOG_NOT_FOUND"));
        assertThat(qaLogRow(otherQaLogId)).containsEntry("answer_text", null);
    }

    @Test
    void 이미_답변한_문항이면_409이고_답변을_덮어쓰지_않는다() throws Exception {
        submit(sessionId, body(qaLogId, "첫 답변", 30)).andExpect(status().isAccepted());

        submit(sessionId, body(qaLogId, "두 번째 답변", 40))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANSWER_ALREADY_SUBMITTED"));

        assertThat(qaLogRow(qaLogId)).containsEntry("answer_text", "첫 답변").containsEntry("answer_time_sec", 30);
        assertThat(events.stream(AnswerSubmittedEvent.class)).hasSize(1);
    }

    @Test
    void 진행_중이_아닌_세션이면_409() throws Exception {
        jdbcTemplate.update("UPDATE interview_sessions SET status = 'ANALYZING' WHERE idx = ?", sessionId);

        submit(sessionId, body(qaLogId, "답변", 30))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATUS"));
        assertThat(events.stream(AnswerSubmittedEvent.class)).isEmpty();
    }

    @Test
    void 같은_문항에_동시에_제출하면_하나만_저장하고_나머지는_409() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> request = () -> {
            start.await();
            return submit(sessionId, body(qaLogId, "동시 답변", 30))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = List.of(executor.submit(request), executor.submit(request));
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(10, TimeUnit.SECONDS));
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        assertThat(qaLogRow(qaLogId)).containsEntry("answer_text", "동시 답변");
    }

    // ---------- helpers ----------

    private JsonNode startSession(TestUser owner) throws Exception {
        aiWorker.stubFor(WireMock.post("/ai/v1/questions/first").willReturn(okJson("""
                        {"questionType": "MAIN", "questionText": "%s", "knowledgeId": 8812}
                        """.formatted(QUESTION_TEXT))));
        String response = mockMvc.perform(post(SESSIONS)
                        .header(HttpHeaders.AUTHORIZATION, owner.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("occupation", "ICT", "experience", "EXPERIENCED"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return jsonMapper.readTree(response);
    }

    private static Map<String, Object> body(long qaLogId, String answerText, int answerTimeSec) {
        return Map.of("qaLogId", qaLogId, "answerText", answerText, "answerTimeSec", answerTimeSec);
    }

    private ResultActions submit(long sessionId, Map<String, Object> request) throws Exception {
        return submit(user, sessionId, request);
    }

    private ResultActions submit(TestUser requester, long sessionId, Map<String, Object> request) throws Exception {
        return mockMvc.perform(post(SESSIONS + "/{sessionId}/answers", sessionId)
                .header(HttpHeaders.AUTHORIZATION, requester.authorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(request)));
    }

    private Map<String, Object> qaLogRow(long id) {
        return jdbcTemplate.queryForMap(
                "SELECT answer_text, answer_word_count, answer_time_sec, analysis_status FROM interview_qa_logs"
                        + " WHERE idx = ?",
                id);
    }
}
