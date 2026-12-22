package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.RefreshCookies;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 아이디 찾기, 비밀번호 재설정·변경 (설계 문서 3-2의 1-8). 메일은 커밋 후 비동기로 나가므로 발송기 대역을 시간 제한을 두고 확인한다.
 *
 * <p>메일 발송기 대역 때문에 컨텍스트를 따로 띄우므로 Consumer Group을 다르게 준다.
 */
@IntegrationTest
@TestPropertySource(properties = "app.notification.consumer-group=notification-sender-account-recovery-test")
class AccountRecoveryIntegrationTest {

    private static final Pattern CODE = Pattern.compile("인증 코드: (\\d{6})");
    private static final String PASSWORD = "password123";
    private static final String NEW_PASSWORD = "newPassword456";

    @MockitoBean
    JavaMailSender mailSender;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TokenService tokenService;

    @Autowired
    UserRepository userRepository;

    String loginId;
    String email;

    @BeforeEach
    void setUp() throws Exception {
        loginId = "u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        email = loginId + "@example.com";
    }

    @Test
    void 아이디_찾기_코드를_확인하면_그_이메일_계정의_아이디를_받고_코드는_한_번만_쓴다() throws Exception {
        signup();

        perform(post("/api/v1/auth/login-id-recovery"), Map.of("email", email)).andExpect(status().isNoContent());
        String code = sentCode("[AI 면접] 아이디 찾기 인증 코드");

        String body = perform(post("/api/v1/auth/login-id-recovery/confirm"), Map.of("email", email, "code", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginId").value(loginId))
                .andExpect(jsonPath("$.oauthProviders").isEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        Contracts.assertValid(Contracts.REST_LOGIN_ID_RECOVERY, body);

        perform(post("/api/v1/auth/login-id-recovery/confirm"), Map.of("email", email, "code", code))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));
    }

    @Test
    void Google로만_가입한_계정은_아이디_없이_Google_계정임을_알_수_있고_비밀번호를_바꿀_수_없다() throws Exception {
        Long userId = insertGoogleOnlyUser();

        perform(post("/api/v1/auth/login-id-recovery"), Map.of("email", email)).andExpect(status().isNoContent());
        String body = perform(
                        post("/api/v1/auth/login-id-recovery/confirm"),
                        Map.of("email", email, "code", sentCode("[AI 면접] 아이디 찾기 인증 코드")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginId").value(nullValue()))
                .andExpect(jsonPath("$.oauthProviders[0]").value("GOOGLE"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        Contracts.assertValid(Contracts.REST_LOGIN_ID_RECOVERY, body);

        String authorization = "Bearer "
                + tokenService
                        .issue(userRepository.findById(userId).orElseThrow(), false)
                        .accessToken();
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPassword").value(false));
        perform(
                        put("/api/v1/users/me/password").header(HttpHeaders.AUTHORIZATION, authorization),
                        Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PASSWORD_NOT_SET"));
    }

    @Test
    void 가입하지_않은_이메일과_아이디가_맞지_않는_이메일도_가입한_경우와_같은_응답이다() throws Exception {
        signup();
        String unknown = "none_" + email;

        // 아이디 찾기: 가입한 이메일과 가입하지 않은 이메일
        for (String target : new String[] {email, unknown}) {
            perform(post("/api/v1/auth/login-id-recovery"), Map.of("email", target))
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));
            expectTooFrequent(post("/api/v1/auth/login-id-recovery"), Map.of("email", target));
        }
        verify(mailSender, timeout(5000)).send(any(SimpleMailMessage.class));

        // 비밀번호 재설정: 일치, 아이디 불일치, 둘 다 없음
        clearInvocations(mailSender);
        String otherEmail = "other_" + email;
        for (Map<String, String> target : new Map[] {
            Map.of("loginId", loginId, "email", email),
            Map.of("loginId", loginId, "email", otherEmail),
            Map.of("loginId", "nobody_" + loginId, "email", unknown)
        }) {
            perform(post("/api/v1/auth/password-reset"), target)
                    .andExpect(status().isNoContent())
                    .andExpect(content().string(""));
            expectTooFrequent(post("/api/v1/auth/password-reset"), target);
        }
        SimpleMailMessage message = lastMail();
        assertThat(message.getTo()).as("일치한 계정에만 보낸다").containsExactly(email);
        verify(mailSender, after(500).times(1)).send(any(SimpleMailMessage.class));

        // 메일을 받지 못한 요청의 코드 확인은 틀린 코드와 같은 오류다.
        perform(post("/api/v1/auth/login-id-recovery/confirm"), Map.of("email", unknown, "code", "123456"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        for (String target : new String[] {otherEmail, unknown}) {
            perform(post("/api/v1/auth/password-reset/confirm"), Map.of("email", target, "code", "123456"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        }
    }

    @Test
    void 재설정하면_새_비밀번호로만_로그인되고_Refresh_Token은_모두_무효_Access_Token은_유효하고_잠금이_풀린다() throws Exception {
        signup();
        JsonNode device1 = login(PASSWORD);
        JsonNode device2 = login(PASSWORD);
        for (int i = 0; i < 5; i++) {
            loginRequest("wrong-password");
        }
        loginRequest(PASSWORD).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        perform(post("/api/v1/auth/password-reset"), Map.of("loginId", loginId, "email", email))
                .andExpect(status().isNoContent());
        String code = sentCode("[AI 면접] 비밀번호 재설정 인증 코드");
        String wrong = code.equals("000000") ? "111111" : "000000";

        complete(code)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));
        perform(post("/api/v1/auth/password-reset/confirm"), Map.of("email", email, "code", wrong))
                .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        perform(post("/api/v1/auth/password-reset/confirm"), Map.of("email", email, "code", code))
                .andExpect(status().isNoContent());
        complete(wrong).andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        complete(code).andExpect(status().isNoContent());
        complete(code)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));

        expectPasswordChanged(device1, device2);
    }

    @Test
    void 다른_용도의_코드로는_비밀번호를_재설정할_수_없다() throws Exception {
        signup();
        perform(post("/api/v1/auth/login-id-recovery"), Map.of("email", email)).andExpect(status().isNoContent());
        String findCode = sentCode("[AI 면접] 아이디 찾기 인증 코드");

        perform(post("/api/v1/auth/password-reset/confirm"), Map.of("email", email, "code", findCode))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));

        clearInvocations(mailSender);
        perform(post("/api/v1/auth/password-reset"), Map.of("loginId", loginId, "email", email))
                .andExpect(status().isNoContent());
        String resetCode = sentCode("[AI 면접] 비밀번호 재설정 인증 코드");
        if (!findCode.equals(resetCode)) {
            perform(post("/api/v1/auth/password-reset/confirm"), Map.of("email", email, "code", findCode))
                    .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        }
    }

    @Test
    void 비밀번호를_바꾸면_새_비밀번호로만_로그인되고_Refresh_Token은_모두_무효_Access_Token은_유효하다() throws Exception {
        signup();
        JsonNode device1 = login(PASSWORD);
        JsonNode device2 = login(PASSWORD);
        String authorization = "Bearer " + device1.get("accessToken").asString();

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(jsonPath("$.hasPassword").value(true));
        perform(
                        put("/api/v1/users/me/password").header(HttpHeaders.AUTHORIZATION, authorization),
                        Map.of("currentPassword", "wrong-password", "newPassword", NEW_PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURRENT_PASSWORD"));
        perform(
                        put("/api/v1/users/me/password").header(HttpHeaders.AUTHORIZATION, authorization),
                        Map.of("currentPassword", PASSWORD, "newPassword", "short"))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        perform(
                        put("/api/v1/users/me/password").header(HttpHeaders.AUTHORIZATION, authorization),
                        Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(RefreshTokenCookies.NAME, 0))
                .andExpect(cookie().path(RefreshTokenCookies.NAME, "/api/v1/auth"));

        expectPasswordChanged(device1, device2);
    }

    @Test
    void 메일_발송에_실패해도_응답은_같다() throws Exception {
        signup();
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        perform(post("/api/v1/auth/login-id-recovery"), Map.of("email", email)).andExpect(status().isNoContent());
        perform(post("/api/v1/auth/password-reset"), Map.of("loginId", loginId, "email", email))
                .andExpect(status().isNoContent());
        verify(mailSender, timeout(5000).times(2)).send(any(SimpleMailMessage.class));
    }

    /** 새 비밀번호로만 로그인되고, 기존 Refresh Token은 모두 쓸 수 없고, 기존 Access Token은 아직 쓸 수 있다. */
    private void expectPasswordChanged(JsonNode... devices) throws Exception {
        loginRequest(PASSWORD).andExpect(status().isUnauthorized());
        login(NEW_PASSWORD);
        for (JsonNode device : devices) {
            mockMvc.perform(post("/api/v1/auth/refresh")
                            .cookie(RefreshCookies.of(device.get("refreshToken").asString())))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
            mockMvc.perform(get("/api/v1/users/me")
                            .header(
                                    HttpHeaders.AUTHORIZATION,
                                    "Bearer " + device.get("accessToken").asString()))
                    .andExpect(status().isOk());
        }
    }

    private void expectTooFrequent(MockHttpServletRequestBuilder request, Map<String, String> body) throws Exception {
        String retryAfter = perform(request, body)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_TOO_FREQUENT"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andReturn()
                .getResponse()
                .getHeader(HttpHeaders.RETRY_AFTER);
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 60);
    }

    private ResultActions complete(String code) throws Exception {
        return perform(
                post("/api/v1/auth/password-reset/complete"),
                Map.of("email", email, "code", code, "newPassword", NEW_PASSWORD));
    }

    private void signup() throws Exception {
        TestUsers.markEmailVerified(jdbcTemplate, email);
        perform(
                        post("/api/v1/auth/signup"),
                        Map.of("loginId", loginId, "password", PASSWORD, "name", "테스터", "email", email))
                .andExpect(status().isCreated());
    }

    private Long insertGoogleOnlyUser() {
        Long userId = jdbcTemplate.queryForObject(
                "INSERT INTO users (name, email) VALUES ('구글', ?) RETURNING idx", Long.class, email);
        jdbcTemplate.update("""
                INSERT INTO user_oauth_connections (user_idx, provider_idx, oauth2_user_id)
                SELECT ?, idx, ? FROM oauth2_providers WHERE name = 'GOOGLE'
                """, userId, "google-" + loginId);
        return userId;
    }

    /** 로그인 응답 본문에 쿠키로 받은 Refresh Token을 {@code refreshToken}으로 덧붙여 돌려준다(기기 하나의 토큰 쌍). */
    private JsonNode login(String password) throws Exception {
        MvcResult result = loginRequest(password).andExpect(status().isOk()).andReturn();
        ObjectNode tokens =
                (ObjectNode) jsonMapper.readTree(result.getResponse().getContentAsString());
        return tokens.put("refreshToken", RefreshCookies.value(result));
    }

    private ResultActions loginRequest(String password) throws Exception {
        return perform(post("/api/v1/auth/login"), Map.of("loginId", loginId, "password", password));
    }

    /** 커밋 후 비동기로 보낸 메일의 제목을 확인하고 코드를 읽는다. */
    private String sentCode(String subject) {
        SimpleMailMessage message = lastMail();
        assertThat(message.getTo()).containsExactly(email);
        assertThat(message.getSubject()).isEqualTo(subject);
        Matcher matcher = CODE.matcher(message.getText());
        assertThat(matcher.find())
                .as("메일 본문에 6자리 코드가 있다: %s", message.getText())
                .isTrue();
        return matcher.group(1);
    }

    private SimpleMailMessage lastMail() {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, timeout(5000).atLeastOnce()).send(captor.capture());
        return captor.getValue();
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, Map<String, String> body) throws Exception {
        return mockMvc.perform(
                request.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)));
    }
}
