package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aiinterview.aiinterviewbackend.notification.application.EmailNotifier;
import com.aiinterview.aiinterviewbackend.notification.application.NotificationProperties;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** 리포트 완료 이메일 발송과 재시도 (설계 문서 3-3의 5장 3번). {@code @Async}가 없는 직접 호출로 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class EmailNotifierTest {

    final JavaMailSender mailSender = mock(JavaMailSender.class);

    @SuppressWarnings("unchecked")
    final ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);

    final EmailNotifier notifier = new EmailNotifier(
            provider,
            new NotificationProperties(
                    "notification-sender",
                    new NotificationProperties.Sse(Duration.ofMinutes(30), Duration.ofSeconds(25)),
                    new NotificationProperties.Email(true, "noreply@ai-interview.test", Duration.ofMillis(1))));

    @Test
    void 받는_사람과_점수를_담아_보낸다() {
        when(provider.getIfAvailable()).thenReturn(mailSender);

        notifier.sendReportReady("user@example.com", "홍길동", 1024L, new BigDecimal("87.50"));

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        SimpleMailMessage message = captor.getValue();
        assertThat(message.getFrom()).isEqualTo("noreply@ai-interview.test");
        assertThat(message.getTo()).containsExactly("user@example.com");
        assertThat(message.getSubject()).isEqualTo("[AI 면접] 면접 리포트가 준비됐습니다");
        assertThat(message.getText()).contains("홍길동님").contains("종합 점수: 87.5점");
    }

    @Test
    void 일시적으로_실패하면_재시도해_보낸다() {
        when(provider.getIfAvailable()).thenReturn(mailSender);
        doThrow(new MailSendException("smtp down"))
                .doThrow(new MailSendException("smtp down"))
                .doNothing()
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        notifier.sendReportReady("user@example.com", "홍길동", 1024L, BigDecimal.TEN);

        verify(mailSender, times(3)).send(any(SimpleMailMessage.class));
    }

    @Test
    void 세_번_재시도해도_실패하면_ERROR_로그만_남기고_예외를_던지지_않는다(CapturedOutput output) {
        when(provider.getIfAvailable()).thenReturn(mailSender);
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatCode(() -> notifier.sendReportReady("user@example.com", "홍길동", 1024L, BigDecimal.TEN))
                .doesNotThrowAnyException();

        verify(mailSender, times(4)).send(any(SimpleMailMessage.class));
        assertThat(output).contains("ERROR").contains("Report email failed. sessionId=1024, retryCount=3");
        assertThat(output).doesNotContain("user@example.com");
    }

    @Test
    void 인증_실패는_재시도하지_않는다() {
        when(provider.getIfAvailable()).thenReturn(mailSender);
        doThrow(new MailAuthenticationException("bad credentials"))
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        assertThatCode(() -> notifier.sendReportReady("user@example.com", "홍길동", 1024L, BigDecimal.TEN))
                .doesNotThrowAnyException();

        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    void SMTP가_설정되지_않았으면_보내지_않고_ERROR_로그를_남긴다(CapturedOutput output) {
        when(provider.getIfAvailable()).thenReturn(null);

        assertThatCode(() -> notifier.sendReportReady("user@example.com", "홍길동", 1024L, BigDecimal.TEN))
                .doesNotThrowAnyException();

        assertThat(output).contains("JavaMailSender is not configured");
    }

    @Test
    void 성공_시_한_번만_보낸다() {
        when(provider.getIfAvailable()).thenReturn(mailSender);
        doNothing().when(mailSender).send(any(SimpleMailMessage.class));

        notifier.sendReportReady("user@example.com", "홍길동", 1024L, null);

        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
    }
}
