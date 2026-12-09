package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.ReportGeneratedMessages;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이메일 알림을 켜면 {@code COMPLETED} 리포트만 사용자 이메일로 보내는지 확인한다 (설계 문서 3-3의 5장 3번).
 *
 * <p>이메일 설정과 메일 발송기 대역 때문에 컨텍스트를 따로 띄우므로, 기본 컨텍스트와 파티션을 나눠 갖지 않게 Consumer Group을 다르게 준다.
 */
@IntegrationTest
@TestPropertySource(
        properties = {
            "app.notification.email.enabled=true",
            "app.notification.email.from=noreply@ai-interview.test",
            "app.notification.consumer-group=notification-sender-email-test"
        })
class ReportEmailIntegrationTest {

    @MockitoBean
    JavaMailSender mailSender;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    TestUser user;
    String email;
    long sessionId;

    @BeforeEach
    void setUp() throws Exception {
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        email = jdbcTemplate.queryForObject("SELECT email FROM users WHERE idx = ?", String.class, user.id());
        sessionId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    @Test
    void 리포트가_완료되면_사용자_이메일로_보낸다() throws Exception {
        String eventId = UUID.randomUUID().toString();

        ReportGeneratedMessages.send(
                kafkaTemplate,
                user.id(),
                eventId,
                ReportGeneratedMessages.completed(jsonMapper, eventId, user.id(), sessionId, 305));

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, timeout(10_000)).send(captor.capture());
        assertThat(captor.getValue().getTo()).containsExactly(email);
        assertThat(captor.getValue().getText()).contains("종합 점수: 87.5점");
    }

    @Test
    void 리포트_생성이_실패하면_이메일을_보내지_않는다() throws Exception {
        String failed = UUID.randomUUID().toString();
        String completed = UUID.randomUUID().toString();

        ReportGeneratedMessages.send(
                kafkaTemplate,
                user.id(),
                failed,
                ReportGeneratedMessages.failed(jsonMapper, failed, user.id(), sessionId));
        // 같은 키라 FAILED 다음에 처리된다. 이 메일이 오면 앞의 FAILED 처리도 끝난 것이다.
        ReportGeneratedMessages.send(
                kafkaTemplate,
                user.id(),
                completed,
                ReportGeneratedMessages.completed(jsonMapper, completed, user.id(), sessionId, 305));

        verify(mailSender, timeout(10_000)).send(any(SimpleMailMessage.class));
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        // COMPLETED 메일이 온 뒤에도 더 보내지 않는지 잠깐 지켜본다.
        verify(mailSender, after(500).times(1)).send(captor.capture());
        assertThat(captor.getValue().getTo()).containsExactly(email);
    }
}
