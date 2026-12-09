package com.aiinterview.aiinterviewbackend.global.kafka;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Kafka 토픽 선언 설정 ({@code app.kafka.topic}). {@link KafkaTopicConfig}가 선언하는 모든 토픽에 같은 값을 쓴다.
 *
 * @param partitions 파티션 수. 같은 키(sessionId·userId)의 메시지는 같은 파티션에 들어가 순서가 보장된다.
 * @param replicas 복제 수. 단일 브로커에서는 1
 */
@ConfigurationProperties("app.kafka.topic")
public record KafkaTopicProperties(int partitions, short replicas) {

    public KafkaTopicProperties {
        if (partitions < 1) {
            throw new IllegalArgumentException("app.kafka.topic.partitions는 1 이상이어야 합니다.");
        }
        if (replicas < 1) {
            throw new IllegalArgumentException("app.kafka.topic.replicas는 1 이상이어야 합니다.");
        }
    }
}
