package com.aiinterview.aiinterviewbackend.interview.application;

/**
 * 메시지 형식이 계약(설계 문서 3-3의 2장)과 달라 다시 처리해도 성공할 수 없다.
 *
 * <p>원인 예외를 받지 않는다. Spring Kafka가 재시도 여부를 맨 안쪽 원인으로 판단하므로, 원인을 붙이면 형식 오류로 보지 않는다.
 */
class InvalidEventException extends RuntimeException {

    InvalidEventException(String message) {
        super(message);
    }
}
