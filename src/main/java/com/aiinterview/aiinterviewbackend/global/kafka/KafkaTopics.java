package com.aiinterview.aiinterviewbackend.global.kafka;

import java.util.List;

/**
 * Kafka 토픽 이름 (설계 문서 3-3의 1장). 실패 격리 토픽은 Spring Kafka 기본값({@code .DLT})이 아닌 {@code <원본>.dlq}를 쓴다.
 */
public final class KafkaTopics {

    public static final String ANSWER_SUBMITTED = "answer.submitted";
    public static final String INTERVIEW_COMPLETED = "interview.completed";
    public static final String REPORT_GENERATED = "report.generated";
    public static final String USER_WITHDRAWN = "user.withdrawn";

    public static final String DLQ_SUFFIX = ".dlq";

    /** 원본 토픽. {@link KafkaTopicConfig}가 각각의 {@code .dlq} 토픽과 함께 선언한다. */
    public static final List<String> SOURCE_TOPICS =
            List.of(ANSWER_SUBMITTED, INTERVIEW_COMPLETED, REPORT_GENERATED, USER_WITHDRAWN);

    private KafkaTopics() {}

    public static String dlq(String topic) {
        return topic + DLQ_SUFFIX;
    }
}
