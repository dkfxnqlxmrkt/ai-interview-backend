package com.aiinterview.aiinterviewbackend.global.kafka;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.stereotype.Component;

/**
 * 브로커가 받은 것을 확인할 때까지 기다리는 발행기. 실패하면 예외를 던지므로 호출한 쪽이 원본(아웃박스 행, Consumer offset)을 남겨 두고 다시 보낼 수
 * 있다.
 *
 * <p>브로커가 멈추면 최대 {@code max.block.ms} + {@link #DELIVERY_TIMEOUT}만큼 막힌다. <b>요청 스레드에서 쓰지 않는다.</b> 요청
 * 스레드는 {@link KafkaEventPublisher}를 쓴다.
 */
@Component
public class KafkaAckSender {

    /** Producer가 이 시간 안에 결과를 확정한다. 기본값(2분)이면 포기한 뒤에도 버퍼에 남은 메시지가 늦게 나가 중복이 쌓인다. */
    private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(5);

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaAckSender(ProducerFactory<String, String> producerFactory) {
        kafkaTemplate = new KafkaTemplate<>(
                producerFactory,
                Map.of(
                        ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) DELIVERY_TIMEOUT.toMillis(),
                        ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) REQUEST_TIMEOUT.toMillis()));
        // 기본 리스너는 실패할 때마다 스택 트레이스를 남긴다. 실패 로그는 호출한 쪽이 남긴다.
        kafkaTemplate.setProducerListener(new ProducerListener<>() {});
    }

    /** @throws KafkaException 제한 시간 안에 확인받지 못했다. 브로커에는 저장됐을 수도 있다. */
    public void send(ProducerRecord<String, String> record) {
        try {
            kafkaTemplate.send(record).get(DELIVERY_TIMEOUT.toMillis() + 1_000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KafkaException("Interrupted while waiting for ack. topic=" + record.topic(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new KafkaException("Not acknowledged. topic=" + record.topic(), e);
        }
    }

    @PreDestroy
    void close() {
        kafkaTemplate.destroy();
    }
}
