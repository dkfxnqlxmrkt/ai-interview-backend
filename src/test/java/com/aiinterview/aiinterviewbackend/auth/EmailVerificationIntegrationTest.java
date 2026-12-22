package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가입 이메일 인증 (설계 문서 3-2의 1-6). 메일 발송기 대역에서 보낸 코드를 읽는다.
 *
 * <p>메일 발송기 대역 때문에 컨텍스트를 따로 띄우므로 Consumer Group을 다르게 준다.
 */
@IntegrationTest
@TestPropertySource(properties = "app.notification.consumer-group=notification-sender-email-verification-test")
class EmailVerificationIntegrationTest {

    private static final Pattern CODE = Pattern.compile("인증 코드: (\\d{6})");

    @MockitoBean
    JavaMailSender mailSender;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    String email;

    @BeforeEach
    void setUp() {
        email = "v_" + UUID.randomUUID().toString().substring(0, 12) + "@example.com";
    }

    @Test
    void 인증을_마친_이메일만_가입되고_인증_전에는_계정이_만들어지지_않는다() throws Exception {
        send(email).andExpect(status().isNoContent());
        String code = lastSentCode();

        signup(email)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        assertThat(userCount(email)).isZero();

        confirm(email, code).andExpect(status().isNoContent());
        signup(email).andExpect(status().isCreated());

        assertThat(userCount(email)).isOne();
        assertThat(verificationCount(email)).as("가입하면 인증 기록을 지운다").isZero();
    }

    @Test
    void 코드를_요청하지_않은_이메일로는_가입할_수_없다() throws Exception {
        signup(email)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        confirm(email, "123456")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));
        assertThat(userCount(email)).isZero();
    }

    @Test
    void 틀린_코드는_거절하고_5번째_실패부터는_맞는_코드도_거절한다() throws Exception {
        send(email).andExpect(status().isNoContent());
        String code = lastSentCode();
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 4; i++) {
            confirm(email, wrong)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        }
        confirm(email, wrong)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("VERIFICATION_ATTEMPTS_EXCEEDED"));
        confirm(email, code)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("VERIFICATION_ATTEMPTS_EXCEEDED"));
        signup(email).andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
        assertThat(userCount(email)).isZero();
    }

    @Test
    void 만료된_코드는_거절한다() throws Exception {
        send(email).andExpect(status().isNoContent());
        String code = lastSentCode();
        jdbcTemplate.update(
                "UPDATE email_verifications SET expires_at = NOW() - INTERVAL '1 second' WHERE email = ?", email);

        confirm(email, code)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));
        signup(email).andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
    }

    @Test
    void 인증_후_가입_유효_시간이_지나면_가입을_거절한다() throws Exception {
        send(email).andExpect(status().isNoContent());
        confirm(email, lastSentCode()).andExpect(status().isNoContent());
        jdbcTemplate.update(
                "UPDATE email_verifications SET verified_at = NOW() - INTERVAL '31 minutes' WHERE email = ?", email);

        signup(email)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
    }

    @Test
    void 재발송_간격_안에는_다시_보내지_않고_간격이_지나면_새_코드만_쓸_수_있다() throws Exception {
        send(email).andExpect(status().isNoContent());
        String first = lastSentCode();

        String retryAfter = mockMvc.perform(post("/api/v1/auth/email-verifications")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("email", email))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_TOO_FREQUENT"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, containsString("Retry-After")))
                .andReturn()
                .getResponse()
                .getHeader(HttpHeaders.RETRY_AFTER);
        assertThat(Integer.parseInt(retryAfter)).as("재발송까지 남은 초").isBetween(1, 60);

        jdbcTemplate.update(
                "UPDATE email_verifications SET sent_at = NOW() - INTERVAL '61 seconds' WHERE email = ?", email);
        clearInvocations(mailSender);
        send(email).andExpect(status().isNoContent());
        String second = lastSentCode();

        if (!first.equals(second)) {
            confirm(email, first).andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_CODE"));
        }
        confirm(email, second).andExpect(status().isNoContent());
    }

    @Test
    void 같은_이메일로_동시에_요청해도_메일은_한_번만_보내고_나머지는_429다() throws Exception {
        // 발송을 늦춰 다른 요청이 앞 요청의 트랜잭션과 겹치게 한다.
        doAnswer(invocation -> {
                    Thread.sleep(300);
                    return null;
                })
                .when(mailSender)
                .send(any(SimpleMailMessage.class));
        int requests = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return send(email).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }

            assertThat(statuses)
                    .containsOnlyOnce(204)
                    .filteredOn(code -> code != 204)
                    .containsOnly(429);
        } finally {
            executor.shutdownNow();
        }
        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
        assertThat(verificationCount(email)).isOne();
    }

    @Test
    void 이미_가입된_이메일에는_코드를_보내지_않는다() throws Exception {
        TestUsers.markEmailVerified(jdbcTemplate, email);
        signup(email).andExpect(status().isCreated());

        send(email)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    void 메일_발송에_실패하면_503이고_코드를_저장하지_않아_바로_다시_요청할_수_있다() throws Exception {
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        send(email)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EMAIL_SEND_FAILED"));
        assertThat(verificationCount(email)).isZero();
    }

    @Test
    void 코드_형식이_숫자_6자리가_아니면_입력값_오류다() throws Exception {
        confirm(email, "12ab")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private String lastSentCode() {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, org.mockito.Mockito.atLeastOnce()).send(captor.capture());
        SimpleMailMessage message = captor.getValue();
        assertThat(message.getTo()).containsExactly(email);
        assertThat(message.getFrom()).isEqualTo("no-reply@ai-interview.localhost");
        Matcher matcher = CODE.matcher(message.getText());
        assertThat(matcher.find())
                .as("메일 본문에 6자리 코드가 있다: %s", message.getText())
                .isTrue();
        return matcher.group(1);
    }

    private ResultActions send(String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/email-verifications")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("email", email))));
    }

    private ResultActions confirm(String email, String code) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/email-verifications/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("email", email, "code", code))));
    }

    private ResultActions signup(String email) throws Exception {
        String loginId = "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return mockMvc.perform(post("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(
                        Map.of("loginId", loginId, "password", "password123", "name", "테스터", "email", email))));
    }

    private long userCount(String email) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
    }

    private long verificationCount(String email) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_verifications WHERE email = ?", Long.class, email);
    }
}
