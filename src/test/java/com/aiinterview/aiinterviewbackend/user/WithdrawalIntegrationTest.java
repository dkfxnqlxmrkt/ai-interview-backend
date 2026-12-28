package com.aiinterview.aiinterviewbackend.user;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import com.aiinterview.aiinterviewbackend.notification.application.SseEmitterRegistry;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import com.aiinterview.aiinterviewbackend.support.RefreshCookies;
import com.aiinterview.aiinterviewbackend.support.ReportGeneratedMessages;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import com.github.tomakehurst.wiremock.client.WireMock;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 회원 탈퇴 (설계 문서 3-2의 1-9, 삭제 범위는 3-1의 11장). */
@IntegrationTest
class WithdrawalIntegrationTest {

    private static final String WITHDRAWAL = "/api/v1/users/me/withdrawal";
    private static final String PASSWORD = "password123";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Autowired
    AuthService authService;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    TokenService tokenService;

    @Autowired
    UserRepository userRepository;

    @Autowired
    SseEmitterRegistry sseEmitterRegistry;

    record Account(Long id, String loginId, String email, String authorization, Cookie refreshToken, Long sessionId) {}

    @Test
    void 탈퇴하면_그_사용자의_데이터만_모든_테이블에서_지워지고_같은_이메일과_아이디로_다시_가입할_수_있다() throws Exception {
        Account leaver = signupWithData();
        Account other = signupWithData();
        // 모든 테이블에 행이 있어야 삭제를 확인하는 의미가 있다.
        Map<String, Integer> before = rowCounts(leaver);
        assertThat(before)
                .allSatisfy((table, count) -> assertThat(count).as(table).isPositive());
        assertThat(before)
                .containsKeys(
                        "users",
                        "user_credentials",
                        "user_oauth_connections",
                        "refresh_tokens",
                        "oauth2_authorization_codes",
                        "oauth2_link_requests",
                        "email_verifications",
                        "interview_sessions",
                        "interview_qa_logs",
                        "interview_reports");
        Map<String, Integer> otherBefore = rowCounts(other);

        withdraw(leaver.authorization(), Map.of("currentPassword", PASSWORD))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(cookie().value(RefreshTokenCookies.NAME, ""))
                .andExpect(cookie().maxAge(RefreshTokenCookies.NAME, 0))
                .andExpect(cookie().path(RefreshTokenCookies.NAME, "/api/v1/auth"));

        assertThat(rowCounts(leaver))
                .allSatisfy((table, count) -> assertThat(count).as(table).isZero());
        assertThat(rowCounts(other)).isEqualTo(otherBefore);

        Account again = signup(leaver.loginId());
        assertThat(again.id()).isNotEqualTo(leaver.id());
        assertThat(again.email()).isEqualTo(leaver.email());
    }

    @Test
    void 탈퇴한_뒤에는_남은_토큰으로_아무것도_만들_수_없다() throws Exception {
        Account account = signupWithData();
        withdraw(account.authorization(), Map.of("currentPassword", PASSWORD)).andExpect(status().isNoContent());

        withdraw(account.authorization(), Map.of("currentPassword", PASSWORD))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(account.refreshToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        WireMockConfiguration.server().resetAll();
        WireMockConfiguration.server()
                .stubFor(WireMock.post(urlEqualTo("/ai/v1/questions/first"))
                        .willReturn(okJson(Contracts.read("ai-worker/examples/questions-first.response.json"))));
        perform(
                        post("/api/v1/interviews/sessions").header(HttpHeaders.AUTHORIZATION, account.authorization()),
                        Map.of("occupation", "ICT", "experience", "NEW"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        assertThat(rowCounts(account))
                .allSatisfy((table, count) -> assertThat(count).as(table).isZero());
    }

    @Test
    void 열린_SSE를_닫고_늦게_온_리포트_이벤트는_오류_없이_처리하며_기록을_만들지_않는다() throws Exception {
        Account account = signupWithData();
        mockMvc.perform(get("/api/v1/notifications/subscribe")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted());
        assertThat(sseEmitterRegistry.connectionCount(account.id())).isEqualTo(1);

        withdraw(account.authorization(), Map.of("currentPassword", PASSWORD)).andExpect(status().isNoContent());
        assertThat(sseEmitterRegistry.connectionCount(account.id())).isZero();

        String completed = UUID.randomUUID().toString();
        String failed = UUID.randomUUID().toString();
        ReportGeneratedMessages.send(
                kafkaTemplate,
                account.id(),
                completed,
                ReportGeneratedMessages.completed(jsonMapper, completed, account.id(), account.sessionId(), 305));
        ReportGeneratedMessages.send(
                kafkaTemplate,
                account.id(),
                failed,
                ReportGeneratedMessages.failed(jsonMapper, failed, account.id(), account.sessionId()));

        // 처리 트랜잭션이 커밋돼야 기록이 남는다. 실패해 재시도·DLQ로 가면 남지 않는다.
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
                                "SELECT COUNT(*) FROM processed_events WHERE event_id IN (?::uuid, ?::uuid)"
                                        + " AND consumer_group = 'notification-sender'",
                                Integer.class,
                                completed,
                                failed))
                        .isEqualTo(2));
        assertThat(rowCounts(account))
                .allSatisfy((table, count) -> assertThat(count).as(table).isZero());
    }

    @Test
    void 탈퇴가_커밋되면_user_withdrawn을_계약대로_한_번_발행하고_롤백되면_발행하지_않는다() throws Exception {
        Account account = signupWithData();
        transactionTemplate.executeWithoutResult(tx -> {
            authService.withdraw(account.id(), PASSWORD, null);
            tx.setRollbackOnly();
        });
        assertThat(userRepository.existsById(account.id())).isTrue();

        // 이어서 커밋한 건만 발행돼야 한다.
        withdraw(account.authorization(), Map.of("currentPassword", PASSWORD)).andExpect(status().isNoContent());

        List<ConsumerRecord<String, String>> records =
                KafkaTestRecords.receive(kafkaAdmin, "user.withdrawn", String.valueOf(account.id()), 1);
        assertThat(records).hasSize(1);
        ConsumerRecord<String, String> record = records.getFirst();
        Contracts.assertValid(Contracts.USER_WITHDRAWN, record.value());
        JsonNode body = jsonMapper.readTree(record.value());
        assertThat(body.get("payload").get("userId").asLong()).isEqualTo(account.id());
        assertThat(KafkaTestRecords.header(record, "X-Event-Id"))
                .isEqualTo(body.get("eventId").asString());
    }

    @Test
    void 비밀번호가_있는_계정은_현재_비밀번호가_맞아야_하고_5회_틀리면_잠긴다() throws Exception {
        Account account = signupWithData();
        Map<String, Integer> before = rowCounts(account);

        // 이메일만으로는 탈퇴할 수 없다. (Google을 함께 연결한 계정도 같다)
        withdraw(account.authorization(), Map.of("email", account.email()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        for (int i = 0; i < 4; i++) {
            withdraw(account.authorization(), Map.of("currentPassword", "wrong-password"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_CURRENT_PASSWORD"));
        }
        withdraw(account.authorization(), Map.of("currentPassword", "wrong-password"))
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
        withdraw(account.authorization(), Map.of("currentPassword", PASSWORD)).andExpect(status().isLocked());

        assertThat(rowCounts(account)).isEqualTo(before);
    }

    @Test
    void 비밀번호가_없는_계정은_자기_이메일을_입력해야_탈퇴한다() throws Exception {
        String email = "google_" + UUID.randomUUID() + "@example.com";
        Long userId = jdbcTemplate.queryForObject(
                "INSERT INTO users (name, email) VALUES ('구글', ?) RETURNING idx", Long.class, email);
        insertGoogleConnection(userId);
        String authorization = "Bearer "
                + tokenService
                        .issue(userRepository.findById(userId).orElseThrow(), false)
                        .accessToken();

        String body = withdraw(authorization, Map.of("email", "other@example.com"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_MISMATCH"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        Contracts.assertValid(Contracts.REST_ERROR, body);
        withdraw(authorization, Map.of("currentPassword", PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        assertThat(userRepository.existsById(userId)).isTrue();

        withdraw(authorization, Map.of("email", email)).andExpect(status().isNoContent());
        assertThat(userRepository.existsById(userId)).isFalse();
    }

    @Test
    void 토큰이_없으면_401() throws Exception {
        perform(post(WITHDRAWAL), Map.of("currentPassword", PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 사용자 데이터가 있는 모든 테이블에 행이 있는 계정을 만든다. */
    private Account signupWithData() throws Exception {
        Account account =
                signup("u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        // 재발급해 직전 토큰을 가리키는 토큰(parent_idx)도 둔다.
        MvcResult refreshed = mockMvc.perform(post("/api/v1/auth/refresh").cookie(account.refreshToken()))
                .andExpect(status().isOk())
                .andReturn();
        insertGoogleConnection(account.id());
        jdbcTemplate.update(
                "INSERT INTO oauth2_authorization_codes (user_idx, code_hash, expires_at) VALUES (?, ?, NOW())",
                account.id(),
                UUID.randomUUID().toString());
        jdbcTemplate.update("""
                INSERT INTO oauth2_link_requests (user_idx, provider_idx, oauth2_user_id, token_hash, expires_at)
                SELECT ?, idx, 'pending', ?, NOW() FROM oauth2_providers WHERE name = 'GOOGLE'
                """, account.id(), UUID.randomUUID().toString());
        for (String purpose : new String[] {"SIGNUP", "FIND_LOGIN_ID", "RESET_PASSWORD"}) {
            jdbcTemplate.update(
                    "INSERT INTO email_verifications (email, purpose, code_hash, expires_at, sent_at)"
                            + " VALUES (?, ?, 'test', NOW(), NOW())",
                    account.email(),
                    purpose);
        }
        Long sessionId = jdbcTemplate.queryForObject(
                "INSERT INTO interview_sessions (user_idx, occupation, experience, status, finished_at)"
                        + " VALUES (?, 'ICT', 'NEW', 'ANALYZING', NOW()) RETURNING idx",
                Long.class,
                account.id());
        jdbcTemplate.update(
                "INSERT INTO interview_qa_logs (session_idx, step, question_type, question_text, answer_text)"
                        + " VALUES (?, 1, 'MAIN', '질문', '답변')",
                sessionId);
        jdbcTemplate.update("""
                INSERT INTO interview_reports
                    (session_idx, total_score, category_scores, overall_feedback, strengths, weaknesses)
                VALUES (?, 80, '{"expertise": 80, "logic": 80, "communication": 80, "attitude": 80}', '총평', '[]', '[]')
                """, sessionId);
        return new Account(
                account.id(),
                account.loginId(),
                account.email(),
                account.authorization(),
                RefreshCookies.of(RefreshCookies.value(refreshed)),
                sessionId);
    }

    private Account signup(String loginId) throws Exception {
        String email = loginId + "@example.com";
        TestUsers.markEmailVerified(jdbcTemplate, email);
        perform(
                        post("/api/v1/auth/signup"),
                        Map.of("loginId", loginId, "password", PASSWORD, "name", "테스터", "email", email))
                .andExpect(status().isCreated());
        MvcResult login = perform(post("/api/v1/auth/login"), Map.of("loginId", loginId, "password", PASSWORD))
                .andExpect(status().isOk())
                .andReturn();
        String accessToken = jsonMapper
                .readTree(login.getResponse().getContentAsString())
                .get("accessToken")
                .asString();
        Long userId = userRepository.findByEmail(email).orElseThrow().getId();
        return new Account(
                userId, loginId, email, "Bearer " + accessToken, RefreshCookies.of(RefreshCookies.value(login)), null);
    }

    private void insertGoogleConnection(Long userId) {
        jdbcTemplate.update("""
                INSERT INTO user_oauth_connections (user_idx, provider_idx, oauth2_user_id)
                SELECT ?, idx, ? FROM oauth2_providers WHERE name = 'GOOGLE'
                """, userId, "google-" + userId);
    }

    /**
     * 사용자를 가리키는 컬럼({@code user_idx}·{@code session_idx}·{@code email})이 있는 모든 테이블의 이 계정 행 수. 테이블을 DB에서
     * 찾으므로, 나중에 추가한 테이블이 탈퇴 때 지워지지 않거나 이 테스트의 데이터에 빠져 있으면 실패한다.
     */
    private Map<String, Integer> rowCounts(Account account) {
        Map<String, Integer> counts = new TreeMap<>();
        jdbcTemplate.query(
                "SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = 'public'"
                        + " AND column_name IN ('user_idx', 'session_idx', 'email')",
                rs -> {
                    String table = rs.getString(1);
                    String column = rs.getString(2);
                    Object value = switch (column) {
                        case "user_idx" -> account.id();
                        case "session_idx" -> account.sessionId();
                        default -> account.email();
                    };
                    counts.put(
                            table,
                            jdbcTemplate.queryForObject(
                                    "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?",
                                    Integer.class,
                                    value));
                });
        return counts;
    }

    private ResultActions withdraw(String authorization, Map<String, String> body) throws Exception {
        return perform(post(WITHDRAWAL).header(HttpHeaders.AUTHORIZATION, authorization), body);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, Map<String, String> body) throws Exception {
        return mockMvc.perform(
                request.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)));
    }
}
