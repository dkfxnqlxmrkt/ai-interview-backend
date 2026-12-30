package com.aiinterview.aiinterviewbackend.global.kafka;

import java.util.Set;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * 원본 토픽 3개와 각각의 {@code .dlq} 토픽, 이 서비스가 탈퇴 소식 처리에 쓰는 {@code user.withdrawn.retry}·{@code .dlq}를 선언한다
 * (설계 문서 3-3의 1장). {@code user.withdrawn}은 계정 서비스가 선언한다.
 *
 * <p>브로커 자동 생성에 의존하지 않는다. 애플리케이션이 뜰 때 {@link KafkaAdmin}이 없는 토픽을 만들고, 있는 토픽은 여기에 적은
 * 설정만 맞춘다({@code spring.kafka.admin.modify-topic-configs}). 파티션이 설정값보다 적으면 늘린다(줄이지는 않는다).
 */
@Configuration(proxyBeanMethods = false)
public class KafkaTopicConfig {

    /** 보관 기간이 무제한인 토픽. 메시지가 사라지면 탈퇴한 회원의 면접 기록이 남는다. */
    private static final Set<String> KEEP_FOREVER =
            Set.of(KafkaTopics.USER_WITHDRAWN_RETRY, KafkaTopics.dlq(KafkaTopics.USER_WITHDRAWN));

    @Bean
    KafkaAdmin.NewTopics kafkaTopics(KafkaTopicProperties properties) {
        NewTopic[] topics = Stream.concat(
                        KafkaTopics.SOURCE_TOPICS.stream().flatMap(topic -> Stream.of(topic, KafkaTopics.dlq(topic))),
                        KEEP_FOREVER.stream())
                .map(name -> topic(name, properties))
                .toArray(NewTopic[]::new);
        return new KafkaAdmin.NewTopics(topics);
    }

    private static NewTopic topic(String name, KafkaTopicProperties properties) {
        TopicBuilder topic =
                TopicBuilder.name(name).partitions(properties.partitions()).replicas(properties.replicas());
        if (KEEP_FOREVER.contains(name)) {
            topic.config(TopicConfig.RETENTION_MS_CONFIG, "-1");
        }
        return topic.build();
    }
}
