package com.aiinterview.aiinterviewbackend.global.kafka;

import java.util.List;

/**
 * Kafka 토픽 이름 (설계 문서 3-3의 1장). 실패 격리 토픽은 Spring Kafka 기본값({@code .DLT})이 아닌 {@code <원본>.dlq}를 쓴다.
 */
public final class KafkaTopics {

    public static final String ANSWER_SUBMITTED = "answer.submitted";
    public static final String INTERVIEW_COMPLETED = "interview.completed";
    public static final String REPORT_GENERATED = "report.generated";

    // 채점·리포트의 요청과 결과 (설계 문서 3-3의 7장). 요청은 app.interview.event-flow-enabled를 켜야 보내고, 결과는 항상 받는다.
    public static final String SCORING_REQUESTED = "scoring.requested";
    public static final String SCORING_FINISHED = "scoring.finished";
    public static final String REPORT_REQUESTED = "report.requested";
    public static final String REPORT_FINISHED = "report.finished";

    /** 계정 서비스가 선언하고 발행한다. 이 서비스는 읽기만 한다. */
    public static final String USER_WITHDRAWN = "user.withdrawn";

    /** {@code user.withdrawn} 처리에 실패한 메시지를 옮겨 다시 시도하는 토픽. 기본 토픽의 다음 메시지가 기다리지 않게 나눴다. */
    public static final String USER_WITHDRAWN_RETRY = "user.withdrawn.retry";

    public static final String DLQ_SUFFIX = ".dlq";

    /** 이 서비스가 선언하는 원본 토픽. {@link KafkaTopicConfig}가 각각의 {@code .dlq} 토픽과 함께 선언한다. */
    public static final List<String> SOURCE_TOPICS = List.of(
            ANSWER_SUBMITTED,
            INTERVIEW_COMPLETED,
            REPORT_GENERATED,
            SCORING_REQUESTED,
            SCORING_FINISHED,
            REPORT_REQUESTED,
            REPORT_FINISHED);

    private KafkaTopics() {}

    public static String dlq(String topic) {
        return topic + DLQ_SUFFIX;
    }
}
