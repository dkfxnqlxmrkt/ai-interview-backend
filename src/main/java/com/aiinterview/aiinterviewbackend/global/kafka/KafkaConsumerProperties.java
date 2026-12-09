package com.aiinterview.aiinterviewbackend.global.kafka;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Kafka Consumer 처리 실패 시 재시도 설정 ({@code app.kafka.consumer}). 기본값은 설계 문서 3-3의 3장(1초 → 2초 → 4초, 최대 3회).
 *
 * @param retry 블로킹 재시도. 모두 실패하면 {@code <원본 토픽>.dlq}로 보낸다.
 */
@ConfigurationProperties("app.kafka.consumer")
public record KafkaConsumerProperties(Retry retry) {

    public KafkaConsumerProperties {
        if (retry == null) {
            throw new IllegalArgumentException("app.kafka.consumer.retry 설정이 필요합니다.");
        }
    }

    /**
     * @param initialInterval 첫 재시도까지 기다리는 시간
     * @param multiplier 재시도마다 대기 시간에 곱하는 값
     * @param maxRetries 최초 처리 외 재시도 횟수
     */
    public record Retry(Duration initialInterval, double multiplier, int maxRetries) {

        public Retry {
            if (initialInterval == null || initialInterval.isNegative()) {
                throw new IllegalArgumentException("app.kafka.consumer.retry.initial-interval은 0 이상이어야 합니다.");
            }
            if (multiplier < 1) {
                throw new IllegalArgumentException("app.kafka.consumer.retry.multiplier는 1 이상이어야 합니다.");
            }
            if (maxRetries < 0) {
                throw new IllegalArgumentException("app.kafka.consumer.retry.max-retries는 0 이상이어야 합니다.");
            }
        }
    }
}
