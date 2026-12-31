package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import com.aiinterview.aiinterviewbackend.interview.domain.CategoryScores;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI Worker의 채점·리포트 결과를 받는다 (설계 문서 3-3의 7장). {@code app.interview.event-flow-enabled}와 상관없이 항상 받는다. 껐을 때도 이미
 * 보낸 요청의 결과를 저장하기 위해서다. 실패 처리는 {@link AnalysisResultKafkaConfig}에 있다.
 */
@Component
@RequiredArgsConstructor
class AnalysisResultConsumer {

    static final String SCORING_GROUP = "interview-scoring-result";
    static final String REPORT_GROUP = "interview-report-result";

    private static final BigDecimal MAX_SCORE = BigDecimal.valueOf(100);
    private static final int MAX_TAGS = 10;
    private static final int MAX_POINTS = 5;

    private final AnalysisResultService resultService;
    private final JsonMapper jsonMapper;

    @KafkaListener(
            id = SCORING_GROUP,
            topics = KafkaTopics.SCORING_FINISHED,
            containerFactory = AnalysisResultKafkaConfig.CONTAINER_FACTORY)
    void consumeScoring(ConsumerRecord<String, String> record) {
        EventMessage message = EventMessage.read(jsonMapper, record.value(), "SCORING_FINISHED");
        // 이어서 보내는 이벤트(리포트 요청 등)가 같은 traceId를 이어받는다.
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, message.traceId())) {
            resultService.saveScoring(scoringResult(message));
        }
    }

    @KafkaListener(
            id = REPORT_GROUP,
            topics = KafkaTopics.REPORT_FINISHED,
            containerFactory = AnalysisResultKafkaConfig.CONTAINER_FACTORY)
    void consumeReport(ConsumerRecord<String, String> record) {
        EventMessage message = EventMessage.read(jsonMapper, record.value(), "REPORT_FINISHED");
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_KEY, message.traceId())) {
            resultService.saveReport(reportResult(message));
        }
    }

    static ScoringResult scoringResult(EventMessage message) {
        JsonNode payload = message.payload();
        ScoringResult.Score score = null;
        if (message.requireCompleted()) {
            score = new ScoringResult.Score(
                    // DB 컬럼(DECIMAL(5,2))에 맞춘다.
                    score(payload, "score").setScale(2, RoundingMode.HALF_UP),
                    text(payload, "feedback"),
                    text(payload, "summary"),
                    tags(payload, "intents", AnalysisRequester.INTENT_CATEGORIES),
                    tags(payload, "emotions", AnalysisRequester.EMOTION_CATEGORIES));
        } else {
            requireNulls(payload, "score", "feedback", "summary", "intents", "emotions");
        }
        return new ScoringResult(
                message.requireId("sessionId"), message.requireId("qaLogId"), message.requireUuid("requestId"), score);
    }

    static ReportResult reportResult(EventMessage message) {
        JsonNode payload = message.payload();
        ReportResult.Report report = null;
        if (message.requireCompleted()) {
            JsonNode scores = payload.path("categoryScores");
            report = new ReportResult.Report(
                    new CategoryScores(
                            score(scores, "expertise").doubleValue(),
                            score(scores, "logic").doubleValue(),
                            score(scores, "communication").doubleValue(),
                            score(scores, "attitude").doubleValue()),
                    text(payload, "overallFeedback"),
                    points(payload, "strengths"),
                    points(payload, "weaknesses"));
        } else {
            requireNulls(payload, "categoryScores", "overallFeedback", "strengths", "weaknesses");
        }
        return new ReportResult(message.requireId("sessionId"), message.requireUuid("requestId"), report);
    }

    private static BigDecimal score(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isNumber()
                || value.decimalValue().signum() < 0
                || value.decimalValue().compareTo(MAX_SCORE) > 0) {
            throw invalid(field);
        }
        return value.decimalValue();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString() || value.asString().isEmpty()) {
            throw invalid(field);
        }
        return value.asString();
    }

    private static List<ScoringResult.Tag> tags(JsonNode payload, String field, Set<String> categories) {
        JsonNode value = payload.path(field);
        if (!value.isArray() || value.size() > MAX_TAGS) {
            throw invalid(field);
        }
        List<ScoringResult.Tag> tags = new ArrayList<>();
        for (JsonNode tag : value) {
            JsonNode expression = tag.path("expression");
            String category = text(tag, "category");
            if (!expression.isString() || !expression.asString().isEmpty() || !categories.contains(category)) {
                throw invalid(field);
            }
            tags.add(new ScoringResult.Tag(text(tag, "text"), "", category));
        }
        return tags;
    }

    private static List<String> points(JsonNode payload, String field) {
        JsonNode value = payload.path(field);
        if (!value.isArray() || value.isEmpty() || value.size() > MAX_POINTS) {
            throw invalid(field);
        }
        List<String> points = new ArrayList<>();
        for (JsonNode point : value) {
            if (!point.isString()) {
                throw invalid(field);
            }
            points.add(point.asString());
        }
        return points;
    }

    private static void requireNulls(JsonNode payload, String... fields) {
        for (String field : fields) {
            if (!payload.path(field).isNull()) {
                throw invalid(field);
            }
        }
    }

    /** 받은 값은 피드백 원문일 수 있어 필드 이름만 남긴다. */
    private static InvalidEventException invalid(String field) {
        return new InvalidEventException("payload의 " + field + "가 없거나 형식이 다릅니다.");
    }
}
