package com.aiinterview.aiinterviewbackend.global;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;

/** 애플리케이션이 뜰 때 토픽 9개(원본 4 + {@code .dlq} 4 + {@code user.withdrawn.retry})가 파티션 3, 복제 1로 만들어지는지 확인한다 (설계 문서 3-3의 1장). */
@IntegrationTest
class KafkaTopicIntegrationTest {

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Test
    void 모든_토픽이_파티션_3개로_생성된다() {
        Map<String, TopicDescription> topics = kafkaAdmin.describeTopics(
                "answer.submitted",
                "answer.submitted.dlq",
                "interview.completed",
                "interview.completed.dlq",
                "report.generated",
                "report.generated.dlq",
                "user.withdrawn",
                "user.withdrawn.retry",
                "user.withdrawn.dlq");

        assertThat(topics).hasSize(9);
        assertThat(topics.values().stream()
                        .collect(Collectors.toMap(
                                TopicDescription::name, d -> d.partitions().size())))
                .allSatisfy(
                        (name, partitions) -> assertThat(partitions).as(name).isEqualTo(3));
        assertThat(topics.values())
                .flatMap(TopicDescription::partitions)
                .allSatisfy(partition -> assertThat(partition.replicas()).hasSize(1));
    }

    @Test
    void 이미_있는_토픽도_탈퇴_토픽만_보관_기간을_무제한으로_바꾼다() throws Exception {
        List<String> withdrawn = List.of("user.withdrawn", "user.withdrawn.retry", "user.withdrawn.dlq");
        List<String> others = List.of("answer.submitted", "report.generated.dlq");
        try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
            setRetention(admin, withdrawn, "3600000");
            setRetention(admin, others, "3600000");

            // 애플리케이션이 뜰 때 하는 일과 같다.
            kafkaAdmin.initialize();

            assertThat(withdrawn)
                    .allSatisfy(topic -> assertThat(retention(admin, topic)).isEqualTo("-1"));
            assertThat(others)
                    .allSatisfy(topic -> assertThat(retention(admin, topic)).isEqualTo("3600000"));
        }
    }

    private static void setRetention(Admin admin, List<String> topics, String value) throws Exception {
        Collection<AlterConfigOp> change =
                List.of(new AlterConfigOp(new ConfigEntry("retention.ms", value), AlterConfigOp.OpType.SET));
        admin.incrementalAlterConfigs(
                        topics.stream().collect(Collectors.toMap(KafkaTopicIntegrationTest::resource, topic -> change)))
                .all()
                .get();
    }

    private static String retention(Admin admin, String topic) throws Exception {
        return admin.describeConfigs(List.of(resource(topic)))
                .all()
                .get()
                .get(resource(topic))
                .get("retention.ms")
                .value();
    }

    private static ConfigResource resource(String topic) {
        return new ConfigResource(ConfigResource.Type.TOPIC, topic);
    }
}
