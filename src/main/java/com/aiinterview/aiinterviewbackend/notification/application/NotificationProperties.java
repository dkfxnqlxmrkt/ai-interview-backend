package com.aiinterview.aiinterviewbackend.notification.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 알림 설정 ({@code app.notification}). SSE 규격은 설계 문서 3-2의 2-3.
 *
 * @param consumerGroup {@code report.generated}를 소비하는 Consumer Group. {@code processed_events.consumer_group}에도 이 값을 쓴다
 * @param sse SSE 연결 유지 설정
 * @param email 리포트 완료 이메일 설정
 */
@ConfigurationProperties("app.notification")
public record NotificationProperties(String consumerGroup, Sse sse, Email email) {

    public NotificationProperties {
        if (consumerGroup == null || consumerGroup.isBlank()) {
            throw new IllegalArgumentException("app.notification.consumer-group 설정이 필요합니다.");
        }
        if (sse == null) {
            throw new IllegalArgumentException("app.notification.sse 설정이 필요합니다.");
        }
        if (email == null) {
            throw new IllegalArgumentException("app.notification.email 설정이 필요합니다.");
        }
    }

    /**
     * @param timeout 연결 유지 시간. 지나면 서버가 연결을 닫고 클라이언트가 재연결한다.
     * @param heartbeatInterval 하트비트(주석 라인) 간격. 프록시 유휴 타임아웃보다 짧아야 한다.
     */
    public record Sse(Duration timeout, Duration heartbeatInterval) {

        public Sse {
            if (timeout == null || !timeout.isPositive()) {
                throw new IllegalArgumentException("app.notification.sse.timeout은 0보다 커야 합니다.");
            }
            if (heartbeatInterval == null || !heartbeatInterval.isPositive()) {
                throw new IllegalArgumentException("app.notification.sse.heartbeat-interval은 0보다 커야 합니다.");
            }
        }
    }

    /**
     * @param enabled 켜져 있으면 {@code COMPLETED} 리포트를 이메일로도 알린다. SMTP 설정({@code MAIL_*})이 필요하다
     * @param from 보내는 사람 주소
     * @param retryDelay 발송 실패 시 첫 재시도까지 기다리는 시간. 재시도마다 2배로 늘린다
     */
    public record Email(boolean enabled, String from, Duration retryDelay) {

        public Email {
            if (enabled && (from == null || from.isBlank())) {
                throw new IllegalArgumentException("app.notification.email.from 설정이 필요합니다.");
            }
            if (retryDelay == null || retryDelay.isNegative()) {
                throw new IllegalArgumentException("app.notification.email.retry-delay는 0 이상이어야 합니다.");
            }
        }
    }
}
