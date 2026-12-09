package com.aiinterview.aiinterviewbackend.notification.application;

import java.math.BigDecimal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 리포트 완료 이메일을 비동기로 보낸다 (설계 문서 3-3의 5장 3번).
 *
 * <p>SMTP 전송 실패({@link MailSendException})는 3회 재시도하고, 그래도 실패하면 {@code ERROR} 로그만 남긴다. 메시지를 다시 처리하지 않으므로 SSE가
 * 중복으로 나가지 않는다. 예외는 밖으로 던지지 않는다.
 */
@Slf4j
@Component
public class EmailNotifier {

    static final int MAX_RETRIES = 3;
    static final String SUBJECT = "[AI 면접] 면접 리포트가 준비됐습니다";

    private final ObjectProvider<JavaMailSender> mailSender;
    private final NotificationProperties.Email properties;
    private final RetryTemplate retryTemplate;

    public EmailNotifier(ObjectProvider<JavaMailSender> mailSender, NotificationProperties properties) {
        this.mailSender = mailSender;
        this.properties = properties.email();
        this.retryTemplate = new RetryTemplate(RetryPolicy.builder()
                .includes(MailSendException.class)
                .maxRetries(MAX_RETRIES)
                .delay(this.properties.retryDelay())
                .multiplier(2)
                .build());
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    @Async
    public void sendReportReady(String to, String name, Long sessionId, BigDecimal totalScore) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            log.error("Report email skipped: JavaMailSender is not configured (MAIL_HOST). sessionId={}", sessionId);
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(to);
        message.setSubject(SUBJECT);
        message.setText(body(name, totalScore));
        try {
            retryTemplate.execute(() -> {
                sender.send(message);
                return null;
            });
            log.info("Report email sent. sessionId={}", sessionId);
        } catch (RetryException ex) {
            log.error(
                    "Report email failed. sessionId={}, retryCount={}",
                    sessionId,
                    ex.getRetryCount(),
                    ex.getLastException());
        }
    }

    private static String body(String name, BigDecimal totalScore) {
        return """
                %s님, 면접 리포트가 준비됐습니다.

                종합 점수: %s점

                AI 면접 서비스에 접속해 문항별 피드백과 강약점을 확인해 보세요.
                """.formatted(
                name, totalScore == null ? "-" : totalScore.stripTrailingZeros().toPlainString());
    }
}
