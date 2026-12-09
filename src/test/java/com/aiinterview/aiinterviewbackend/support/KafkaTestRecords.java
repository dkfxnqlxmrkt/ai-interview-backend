package com.aiinterview.aiinterviewbackend.support;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * 테스트에서 토픽의 메시지를 읽는다. 토픽은 모든 테스트가 공유하므로 메시지 키(테스트가 만든 sessionId·userId)로 걸러서 본다.
 *
 * <p>Consumer Group 없이 파티션을 직접 할당해 처음부터 읽으므로 애플리케이션 Consumer의 오프셋에 영향을 주지 않는다.
 */
public final class KafkaTestRecords {

    private static final Duration RECEIVE_TIMEOUT = Duration.ofSeconds(10);
    /** 기대한 건수를 받은 뒤 더 오는 메시지가 없는지 확인하는 시간 */
    private static final Duration SETTLE_TIME = Duration.ofSeconds(1);

    private KafkaTestRecords() {}

    /** {@code key}인 메시지를 {@code expected}건 받거나 시간이 다 될 때까지 읽고, 잠깐 더 읽어 초과분도 함께 돌려준다. */
    public static List<ConsumerRecord<String, String>> receive(
            KafkaAdmin kafkaAdmin, String topic, String key, int expected) {
        Map<String, Object> config = new HashMap<>(kafkaAdmin.getConfigurationProperties());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(info -> new TopicPartition(topic, info.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long receiveDeadline = System.nanoTime() + RECEIVE_TIMEOUT.toNanos();
            while (found.size() < expected && System.nanoTime() < receiveDeadline) {
                pollInto(consumer, key, found);
            }
            long settleDeadline = System.nanoTime() + SETTLE_TIME.toNanos();
            while (System.nanoTime() < settleDeadline) {
                pollInto(consumer, key, found);
            }
        }
        return found;
    }

    public static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static void pollInto(
            KafkaConsumer<String, String> consumer, String key, List<ConsumerRecord<String, String>> found) {
        for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
            if (key.equals(record.key())) {
                found.add(record);
            }
        }
    }
}
