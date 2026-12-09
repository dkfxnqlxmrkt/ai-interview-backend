package com.aiinterview.aiinterviewbackend.global.kafka;

/**
 * 메시지 형식이 계약(설계 문서 3-3의 2장)과 달라 다시 처리해도 성공할 수 없는 경우. 재시도 없이 바로 DLQ로 보낸다 ({@link KafkaConsumerConfig}).
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}
