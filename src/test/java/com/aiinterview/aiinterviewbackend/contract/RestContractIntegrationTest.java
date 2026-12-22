package com.aiinterview.aiinterviewbackend.contract;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.application.OAuth2AuthorizationCodeService;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.RefreshCookies;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * frontend가 호출하는 REST 응답(인증·사용자·면접 세션·리포트·공통 오류)이 레포 간 계약 {@code contracts/rest/**}에 맞는지 확인한다.
 *
 * <p>면접 흐름을 한 번 실제로 진행하면서 그 과정에서 Core API가 AI Worker로 보내는 요청도 {@code contracts/ai-worker/*.request}로 검증한다. AI
 * Worker 응답은 계약 예시를 그대로 쓴다.
 */
@IntegrationTest
class RestContractIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";
    private static final String FIRST = "/ai/v1/questions/first";
    private static final String NEXT = "/ai/v1/questions/next";
    private static final String PASSWORD = "password123";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    OAuth2AuthorizationCodeService authorizationCodeService;

    @Autowired
    UserRepository userRepository;

    @Autowired
    TransactionTemplate transactionTemplate;

    String loginId;
    long userId;
    String authorization;
    String refreshToken;

    @BeforeEach
    void setUp() throws Exception {
        WireMockConfiguration.server().resetAll();
        loginId = "contract_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        TestUsers.markEmailVerified(jdbcTemplate, loginId + "@example.com");
        JsonNode signup = perform(
                post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "loginId",
                                loginId,
                                "password",
                                PASSWORD,
                                "name",
                                "계약",
                                "email",
                                loginId + "@example.com"))),
                status().isCreated(),
                Contracts.REST_SIGNUP);
        userId = signup.get("userId").asLong();
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("loginId", loginId, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        String body = login.getResponse().getContentAsString();
        Contracts.assertValid(Contracts.REST_TOKEN, body);
        authorization = "Bearer " + jsonMapper.readTree(body).get("accessToken").asString();
        refreshToken = RefreshCookies.value(login);
    }

    // ---------- 인증 ----------

    @Test
    void 토큰_재발급과_OAuth_코드_교환_응답() throws Exception {
        perform(
                post("/api/v1/auth/refresh").cookie(RefreshCookies.of(refreshToken)),
                status().isOk(),
                Contracts.REST_TOKEN);

        String code = transactionTemplate.execute(tx ->
                authorizationCodeService.create(userRepository.findById(userId).orElseThrow()));
        perform(
                post("/api/v1/auth/oauth2/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("code", code))),
                status().isOk(),
                Contracts.REST_TOKEN);

        // 일회용 코드 재사용
        perform(
                post("/api/v1/auth/oauth2/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("code", code))),
                status().isUnauthorized(),
                Contracts.REST_ERROR);
    }

    // ---------- 사용자 ----------

    @Test
    void 내_프로필_조회와_수정_응답() throws Exception {
        JsonNode empty = perform(authorized(get("/api/v1/users/me")), status().isOk(), Contracts.REST_ME);
        assertThat(empty.get("oauthConnections").isEmpty()).isTrue();

        jdbcTemplate.update("""
                INSERT INTO user_oauth_connections (user_idx, provider_idx, oauth2_user_id)
                SELECT ?, idx, ? FROM oauth2_providers WHERE name = 'GOOGLE'
                """, userId, "google-" + UUID.randomUUID());
        String phone =
                "010-" + String.format("%08d", Math.floorMod(UUID.randomUUID().hashCode(), 100_000_000));
        JsonNode updated = perform(
                authorized(patch("/api/v1/users/me"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "name", "계약수정", "phoneNumber", phone, "birthDate", "1998-03-15", "gender", "M"))),
                status().isOk(),
                Contracts.REST_ME);
        assertThat(updated.get("oauthConnections")).hasSize(1);
    }

    // ---------- 면접 흐름 ----------

    @Test
    void 면접_진행부터_리포트까지_응답과_AI_Worker_요청() throws Exception {
        WireMockConfiguration.server()
                .stubFor(WireMock.post(FIRST)
                        .willReturn(okJson(Contracts.read("ai-worker/examples/questions-first.response.json"))));
        WireMockConfiguration.server()
                .stubFor(WireMock.post(NEXT)
                        .willReturn(
                                okJson(Contracts.read("ai-worker/examples/questions-next.response--follow-up.json"))));

        JsonNode created = perform(
                authorized(post(SESSIONS))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT", "experience", "EXPERIENCED"))),
                status().isCreated(),
                Contracts.REST_CREATE_SESSION);
        Contracts.assertValid(Contracts.AI_FIRST_REQUEST, lastAiWorkerRequest(FIRST));
        long sessionId = created.get("sessionId").asLong();
        long firstQaLogId = created.get("question").get("qaLogId").asLong();
        String session = SESSIONS + "/" + sessionId;

        mockMvc.perform(authorized(post(session + "/answers"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(
                                Map.of("qaLogId", firstQaLogId, "answerText", "캐시를 도입했습니다.", "answerTimeSec", 40))))
                .andExpect(status().isAccepted());

        perform(authorized(post(session + "/questions/next")), status().isOk(), Contracts.REST_NEXT_QUESTION);
        Contracts.assertValid(Contracts.AI_NEXT_REQUEST, lastAiWorkerRequest(NEXT));

        // 두 번째 문항은 답하지 않고 종료 → SKIPPED
        perform(authorized(post(session + "/finish")), status().isAccepted(), Contracts.REST_FINISH);

        perform(authorized(get(SESSIONS)), status().isOk(), Contracts.REST_LIST_SESSIONS);
        JsonNode analyzing = perform(authorized(get(session)), status().isOk(), Contracts.REST_GET_SESSION);
        assertThat(analyzing.get("status").asString()).isEqualTo("ANALYZING");
        perform(authorized(get(session + "/report")), status().isConflict(), Contracts.REST_ERROR);

        completeWithReport(sessionId, firstQaLogId);

        JsonNode completed = perform(authorized(get(session)), status().isOk(), Contracts.REST_GET_SESSION);
        assertThat(completed.get("status").asString()).isEqualTo("COMPLETED");
        JsonNode list = perform(authorized(get(SESSIONS)), status().isOk(), Contracts.REST_LIST_SESSIONS);
        assertThat(list.get("content").get(0).get("totalScore").isNumber()).isTrue();
        JsonNode report = perform(authorized(get(session + "/report")), status().isOk(), Contracts.REST_GET_REPORT);
        assertThat(report.get("items")).hasSize(2);
    }

    @Test
    void 답변_없이_종료한_면접_응답() throws Exception {
        WireMockConfiguration.server()
                .stubFor(WireMock.post(FIRST)
                        .willReturn(okJson(Contracts.read("ai-worker/examples/questions-first.response.json"))));
        JsonNode created = perform(
                authorized(post(SESSIONS))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT", "experience", "EXPERIENCED"))),
                status().isCreated(),
                Contracts.REST_CREATE_SESSION);
        String session = SESSIONS + "/" + created.get("sessionId").asLong();

        JsonNode finished =
                perform(authorized(post(session + "/finish")), status().isAccepted(), Contracts.REST_FINISH);
        assertThat(finished.get("status").asString()).isEqualTo("NO_ANSWER");
        JsonNode detail = perform(authorized(get(session)), status().isOk(), Contracts.REST_GET_SESSION);
        assertThat(detail.get("status").asString()).isEqualTo("NO_ANSWER");
        JsonNode list = perform(authorized(get(SESSIONS)), status().isOk(), Contracts.REST_LIST_SESSIONS);
        assertThat(list.get("content").get(0).get("status").asString()).isEqualTo("NO_ANSWER");
        perform(authorized(get(session + "/report")), status().isConflict(), Contracts.REST_ERROR);
    }

    @Test
    void 이어할_수_있는_시간이_지난_면접_응답() throws Exception {
        WireMockConfiguration.server()
                .stubFor(WireMock.post(FIRST)
                        .willReturn(okJson(Contracts.read("ai-worker/examples/questions-first.response.json"))));
        JsonNode created = perform(
                authorized(post(SESSIONS))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT", "experience", "EXPERIENCED"))),
                status().isCreated(),
                Contracts.REST_CREATE_SESSION);
        long sessionId = created.get("sessionId").asLong();
        String session = SESSIONS + "/" + sessionId;

        JsonNode inProgress = perform(authorized(get(session)), status().isOk(), Contracts.REST_GET_SESSION);
        assertThat(inProgress.get("answerRemainingSec").isInt()).isTrue();

        jdbcTemplate.update(
                "UPDATE interview_sessions SET created_at = created_at - INTERVAL '24 hours' WHERE idx = ?", sessionId);

        JsonNode detail = perform(authorized(get(session)), status().isOk(), Contracts.REST_GET_SESSION);
        assertThat(detail.get("status").asString()).isEqualTo("ABANDONED");
        assertThat(detail.get("answerRemainingSec").isNull()).isTrue();
        JsonNode list = perform(authorized(get(SESSIONS)), status().isOk(), Contracts.REST_LIST_SESSIONS);
        assertThat(list.get("content").get(0).get("status").asString()).isEqualTo("ABANDONED");
        perform(authorized(post(session + "/finish")), status().isConflict(), Contracts.REST_ERROR);
    }

    // ---------- 공통 오류 ----------

    @Test
    void 입력값_검증_실패_응답() throws Exception {
        JsonNode error = perform(
                authorized(post(SESSIONS))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT"))),
                status().isBadRequest(),
                Contracts.REST_ERROR);
        assertThat(error.get("fieldErrors")).isNotEmpty();
        // JVM 기본 시간대(CI는 UTC)와 무관하게 Asia/Seoul 오프셋 (3-2 문서 1-3)
        assertThat(error.get("timestamp").asString()).endsWith("+09:00");
    }

    @Test
    void 인증_실패_응답() throws Exception {
        perform(get("/api/v1/users/me"), status().isUnauthorized(), Contracts.REST_ERROR);
        perform(
                get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer invalid"),
                status().isUnauthorized(),
                Contracts.REST_ERROR);
        perform(
                post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("loginId", loginId, "password", "wrong-password"))),
                status().isUnauthorized(),
                Contracts.REST_ERROR);
    }

    @Test
    void 없는_세션_응답() throws Exception {
        perform(authorized(get(SESSIONS + "/" + Long.MAX_VALUE)), status().isNotFound(), Contracts.REST_ERROR);
    }

    @Test
    void AI_Worker_오류_응답() throws Exception {
        WireMockConfiguration.server()
                .stubFor(WireMock.post(FIRST)
                        .willReturn(aResponse()
                                .withStatus(503)
                                .withHeader("Content-Type", "application/json")
                                .withBody(Contracts.read(
                                        "ai-worker/examples/error.response--knowledge-not-found.json"))));

        JsonNode error = perform(
                authorized(post(SESSIONS))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("occupation", "ICT", "experience", "NEW"))),
                status().isServiceUnavailable(),
                Contracts.REST_ERROR);
        assertThat(error.get("code").asString()).isEqualTo("AI_WORKER_UNAVAILABLE");
    }

    // ---------- helpers ----------

    /** AI Worker가 할 일(채점·리포트 저장, COMPLETED 전환)을 DB에 직접 반영한다. */
    private void completeWithReport(long sessionId, long qaLogId) {
        jdbcTemplate.update("""
                UPDATE interview_qa_logs SET score = 88.0, ai_feedback = '수치 근거가 좋습니다.', analysis_status = 'COMPLETED'
                WHERE idx = ?
                """, qaLogId);
        jdbcTemplate.update("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, 88.0,
                        '{"expertise": 90.0, "logic": 85.0, "communication": 88.0, "attitude": 87.0}'::jsonb,
                        '전반적으로 논리적입니다.', '["구체적인 수치 제시"]'::jsonb, '["결론이 늦음"]'::jsonb)
                """, sessionId);
        jdbcTemplate.update(
                "UPDATE interview_sessions SET status = 'COMPLETED', completed_at = NOW() WHERE idx = ?", sessionId);
    }

    /** 요청을 보내 상태를 확인하고, 응답 본문을 계약으로 검증해 돌려준다. */
    private JsonNode perform(MockHttpServletRequestBuilder request, ResultMatcher expectedStatus, String schema)
            throws Exception {
        String body = mockMvc.perform(request)
                .andExpect(expectedStatus)
                .andReturn()
                .getResponse()
                .getContentAsString();
        Contracts.assertValid(schema, body);
        return jsonMapper.readTree(body);
    }

    private MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, authorization);
    }

    private String lastAiWorkerRequest(String path) {
        List<LoggedRequest> requests = WireMockConfiguration.server().findAll(postRequestedFor(urlEqualTo(path)));
        assertThat(requests).isNotEmpty();
        return requests.getLast().getBodyAsString();
    }

    private String json(Object value) {
        return jsonMapper.writeValueAsString(value);
    }
}
