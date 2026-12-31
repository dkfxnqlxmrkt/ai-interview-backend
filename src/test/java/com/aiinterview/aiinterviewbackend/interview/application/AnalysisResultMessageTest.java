package com.aiinterview.aiinterviewbackend.interview.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.support.Contracts;
import java.net.ConnectException;
import java.sql.SQLException;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 채점·리포트 결과의 형식 확인(계약 스키마와 같은 것을 형식 오류로 보는지)과 DB 오류 분류. */
class AnalysisResultMessageTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void 계약_예시를_읽는다() {
        ScoringResult scored = scoring(example("scoring.finished--completed"));
        assertThat(scored.sessionId()).isEqualTo(1024);
        assertThat(scored.qaLogId()).isEqualTo(5012);
        assertThat(scored.requestId()).isEqualTo(UUID.fromString("aa0e8400-e29b-41d4-a716-446655440001"));
        assertThat(scored.score().score()).isEqualByComparingTo("82");
        assertThat(scored.score().intents())
                .singleElement()
                .satisfies(tag -> assertThat(tag.category()).isEqualTo("technology"));
        assertThat(scoring(example("scoring.finished--no-answer")).score().emotions())
                .isEmpty();
        assertThat(scoring(example("scoring.finished--failed")).score()).isNull();

        ReportResult report = report(example("report.finished--completed"));
        assertThat(report.report().categoryScores().attitude()).isEqualTo(88);
        assertThat(report.report().strengths()).hasSize(1);
        assertThat(report(example("report.finished--failed")).report()).isNull();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "scoring.finished--completed|SCORING_FINISHED|REPORT_FINISHED",
                "scoring.finished--completed|1024|0",
                "scoring.finished--completed|5012|\"5012\"",
                "scoring.finished--completed|aa0e8400-e29b-41d4-a716-446655440001|1-1-1-1-1",
                "scoring.finished--completed|COMPLETED|DONE",
                "scoring.finished--completed|COMPLETED|FAILED",
                "scoring.finished--failed|FAILED|COMPLETED",
                "scoring.finished--completed|82.0|100.01",
                "scoring.finished--completed|82.0|-1",
                "scoring.finished--completed|82.0|\"82\"",
                "scoring.finished--completed|82.0|null",
                "scoring.finished--completed|\"feedback\"|\"comment\"",
                "scoring.finished--completed|\"expression\": \"\"|\"expression\": \"x\"",
                "scoring.finished--completed|\"technology\"|\"neutral\"",
                "scoring.finished--completed|\"neutral\"|\"technology\"",
                "scoring.finished--no-answer|\"답변하지 않음\"|\"\"",
                "scoring.finished--no-answer|\"intents\": []|\"intents\": {}",
                "report.finished--completed|\"logic\": 78|\"logic\": 101",
                "report.finished--completed|\"logic\"|\"logics\"",
                "report.finished--completed|\"overallFeedback\"|\"feedback\"",
                "report.finished--completed|\"꼬리질문에 답하지 못했습니다.\"|",
                "report.finished--completed|\"꼬리질문에 답하지 못했습니다.\"|1",
                "report.finished--completed|COMPLETED|FAILED",
            })
    void 계약과_다르면_형식_오류다(String name, String from, String to) {
        String original = example(name);
        String message = original.replace(from, to == null ? "" : to);
        assertThat(message).isNotEqualTo(original);
        String topic = name.substring(0, name.indexOf("--"));
        assertThat(Contracts.validate("events/" + topic + ".schema.json", message))
                .isNotEmpty();

        assertThatThrownBy(() -> read(topic, message))
                .isInstanceOf(InvalidEventException.class)
                .hasNoCause()
                .message()
                .doesNotContain("장애", "꼬리질문");
    }

    @ParameterizedTest
    @ValueSource(strings = {"score", "feedback", "summary", "intents", "emotions"})
    void 실패_결과에_결과_값의_키가_없으면_형식_오류다(String field) {
        ObjectNode message = (ObjectNode) JSON.readTree(example("scoring.finished--failed"));
        ((ObjectNode) message.get("payload")).remove(field);

        assertThatThrownBy(() -> scoring(message.toString())).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void 모르는_필드는_무시한다() {
        ObjectNode message = (ObjectNode) JSON.readTree(example("report.finished--completed"));
        ((ObjectNode) message.get("payload")).put("model", "new");

        assertThatCode(() -> report(message.toString())).doesNotThrowAnyException();
    }

    static Stream<Exception> transientFailures() {
        return Stream.of(
                new CannotCreateTransactionException("connect", new ConnectException("refused")),
                // 커밋하다 접속이 끊긴 경우
                new JpaSystemException(new RuntimeException(new SQLException("terminated", "57P01"))),
                new JpaSystemException(new RuntimeException(new SQLException("deadlock", "40P01"))),
                // 끊긴 연결의 롤백이 실패한 경우 (Hikari)
                new JpaSystemException(new RuntimeException(new SQLException("Connection is closed"))),
                new JpaSystemException(new RuntimeException(new SQLException("connection", "08006"))));
    }

    @ParameterizedTest
    @MethodSource("transientFailures")
    void 기다리면_풀리는_DB_오류를_가려낸다(Exception failure) {
        assertThat(AnalysisResultKafkaConfig.isTransientDbFailure(failure)).isTrue();
    }

    @Test
    void 제약_위반과_DB와_무관한_오류는_기다려도_풀리지_않는다() {
        assertThat(AnalysisResultKafkaConfig.isTransientDbFailure(
                        new DataIntegrityViolationException("check", new SQLException("check", "23514"))))
                .isFalse();
        assertThat(AnalysisResultKafkaConfig.isTransientDbFailure(new IllegalStateException()))
                .isFalse();
    }

    private static String example(String name) {
        return Contracts.read("events/examples/" + name + ".json");
    }

    private static Object read(String topic, String message) {
        return topic.equals("scoring.finished") ? scoring(message) : report(message);
    }

    private static ScoringResult scoring(String message) {
        return AnalysisResultConsumer.scoringResult(EventMessage.read(JSON, message, "SCORING_FINISHED"));
    }

    private static ReportResult report(String message) {
        return AnalysisResultConsumer.reportResult(EventMessage.read(JSON, message, "REPORT_FINISHED"));
    }
}
