package com.aiinterview.aiinterviewbackend.notification.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 알림 설정 ({@code app.notification}). SSE 규격은 설계 문서 3-2의 2-3.
 *
 * @param consumerGroup {@code report.generated}를 소비하는 Consumer Group. {@code processed_events.consumer_group}에도 이 값을 쓴다
 * @param sse SSE 연결 유지 설정
 */
@ConfigurationProperties("app.notification")
public record NotificationProperties(String consumerGroup, Sse sse) {

    public NotificationProperties {
        if (consumerGroup == null || consumerGroup.isBlank()) {
            throw new IllegalArgumentException("app.notification.consumer-group 설정이 필요합니다.");
        }
        if (sse == null) {
            throw new IllegalArgumentException("app.notification.sse 설정이 필요합니다.");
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
}
