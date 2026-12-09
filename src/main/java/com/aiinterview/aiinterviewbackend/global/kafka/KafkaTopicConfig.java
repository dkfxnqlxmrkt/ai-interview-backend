package com.aiinterview.aiinterviewbackend.global.kafka;

import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * 원본 토픽 3개와 각각의 {@code .dlq} 토픽 3개를 선언한다 (설계 문서 3-3의 1장).
 *
 * <p>브로커 자동 생성에 의존하지 않는다. 애플리케이션이 뜰 때 {@link KafkaAdmin}이 없는 토픽을 만들고, 있는 토픽은 그대로 둔다.
 * 파티션이 설정값보다 적으면 늘린다(줄이지는 않는다).
 */
@Configuration(proxyBeanMethods = false)
public class KafkaTopicConfig {

    @Bean
    KafkaAdmin.NewTopics kafkaTopics(KafkaTopicProperties properties) {
        NewTopic[] topics = KafkaTopics.SOURCE_TOPICS.stream()
                .flatMap(topic -> Stream.of(topic, KafkaTopics.dlq(topic)))
                .map(name -> TopicBuilder.name(name)
                        .partitions(properties.partitions())
                        .replicas(properties.replicas())
                        .build())
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(topics);
    }
}
