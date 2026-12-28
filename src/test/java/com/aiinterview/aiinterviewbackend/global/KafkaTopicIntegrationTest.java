package com.aiinterview.aiinterviewbackend.global;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.TopicDescription;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;

/** 애플리케이션이 뜰 때 토픽 8개(원본 4 + {@code .dlq} 4)가 파티션 3, 복제 1로 만들어지는지 확인한다 (설계 문서 3-3의 1장). */
@IntegrationTest
class KafkaTopicIntegrationTest {

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Test
    void 원본_토픽과_DLQ_토픽이_파티션_3개로_생성된다() {
        Map<String, TopicDescription> topics = kafkaAdmin.describeTopics(
                "answer.submitted",
                "answer.submitted.dlq",
                "interview.completed",
                "interview.completed.dlq",
                "report.generated",
                "report.generated.dlq",
                "user.withdrawn",
                "user.withdrawn.dlq");

        assertThat(topics).hasSize(8);
        assertThat(topics.values().stream()
                        .collect(Collectors.toMap(
                                TopicDescription::name, d -> d.partitions().size())))
                .allSatisfy(
                        (name, partitions) -> assertThat(partitions).as(name).isEqualTo(3));
        assertThat(topics.values())
                .flatMap(TopicDescription::partitions)
                .allSatisfy(partition -> assertThat(partition.replicas()).hasSize(1));
    }
}
