package com.aiinterview.aiinterviewbackend.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaEventPublisher;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브로커에 연결할 수 없을 때 발행기가 요청에 영향을 주지 않는지 확인한다. AFTER_COMMIT 리스너에서 예외가 나면 커밋된 요청이 500으로 응답하고,
 * MDC를 지우면 그 요청의 이후 로그에서 traceId가 빠진다.
 */
class KafkaEventPublisherTest {

    private static final Duration MAX_BLOCK = Duration.ofMillis(500);

    final DefaultKafkaProducerFactory<String, String> producerFactory = new DefaultKafkaProducerFactory<>(Map.of(
            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
            "localhost:1",
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
            StringSerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
            StringSerializer.class,
            ProducerConfig.MAX_BLOCK_MS_CONFIG,
            (int) MAX_BLOCK.toMillis()));

    final KafkaEventPublisher publisher = new KafkaEventPublisher(
            new KafkaTemplate<>(producerFactory), JsonMapper.builder().build());

    @AfterEach
    void tearDown() {
        producerFactory.destroy();
        MDC.clear();
    }

    @Test
    void 브로커에_연결할_수_없어도_예외를_던지지_않고_max_block_ms_안에_돌아온다() {
        long start = System.nanoTime();

        assertThatCode(() -> publisher.publish("answer.submitted", "1", "ANSWER_SUBMITTED", Map.of("sessionId", 1)))
                .doesNotThrowAnyException();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(MAX_BLOCK.plusSeconds(2));
    }

    @Test
    void 발행_실패_로그를_남긴_뒤에도_요청의_MDC는_그대로다() {
        MDC.put("traceId", "request-trace");

        publisher.publish("answer.submitted", "1", "ANSWER_SUBMITTED", Map.of("sessionId", 1));

        assertThat(MDC.get("traceId")).isEqualTo("request-trace");
        assertThat(MDC.get("eventId")).isNull();
    }
}
