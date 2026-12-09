package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.aiinterview.aiinterviewbackend.notification.application.NotificationService;
import com.aiinterview.aiinterviewbackend.notification.application.ReportGeneratedPayload;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.KafkaTestRecords;
import com.aiinterview.aiinterviewbackend.support.ReportGeneratedMessages;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code report.generated} 처리 실패 시 재시도 후 {@code report.generated.dlq}에 적재하는지 확인한다 (설계 문서 3-3의 3장 4번).
 *
 * <p>처리 서비스를 spy로 바꾸므로 Spring 컨텍스트를 따로 띄운다. 기본 컨텍스트의 Consumer와 파티션을 나눠 갖지 않도록 Consumer Group을 다르게 준다.
 * 두 컨텍스트가 모두 떠 있으면 같은 메시지를 각자 처리하므로, 형식 오류 메시지는 DLQ에 두 번 들어갈 수 있다.
 */
@IntegrationTest
@TestPropertySource(properties = "app.notification.consumer-group=notification-sender-dlq-test")
class ReportConsumerDlqIntegrationTest {

    private static final String DLQ = "report.generated.dlq";

    @MockitoSpyBean
    NotificationService notificationService;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Autowired
    JsonMapper jsonMapper;

    final long userId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);

    @Test
    void 처리가_계속_실패하면_3회_재시도_후_같은_파티션의_DLQ에_적재한다() throws Exception {
        doThrow(new IllegalStateException("simulated failure"))
                .when(notificationService)
                .handleReportGenerated(any(), argThat((ReportGeneratedPayload p) -> p != null && p.userId() == userId));
        String eventId = UUID.randomUUID().toString();
        String message = ReportGeneratedMessages.completed(jsonMapper, eventId, userId, 1024, 305);

        RecordMetadata sent = ReportGeneratedMessages.send(kafkaTemplate, userId, eventId, message);

        verify(notificationService, timeout(15_000).times(4))
                .handleReportGenerated(eq(UUID.fromString(eventId)), any());
        ConsumerRecord<String, String> dlq = dlqRecords(1).getFirst();
        assertThat(dlq.partition()).isEqualTo(sent.partition());
        assertThat(dlq.value()).isEqualTo(message);
        assertThat(KafkaTestRecords.header(dlq, "X-Retry-Count")).isEqualTo("3");
        assertThat(KafkaTestRecords.header(dlq, "X-Event-Id")).isEqualTo(eventId);
        assertThat(KafkaTestRecords.header(dlq, "X-Trace-Id")).isEqualTo("worker-trace");
        assertThat(dlq.headers().lastHeader("kafka_deliveryAttempt")).isNull();
        verify(notificationService, times(4)).handleReportGenerated(eq(UUID.fromString(eventId)), any());
    }

    @Test
    void JSON_형식이_잘못된_메시지는_재시도_없이_DLQ에_적재한다() throws Exception {
        ReportGeneratedMessages.send(kafkaTemplate, userId, UUID.randomUUID().toString(), "{not-json");

        assertDeadLetteredWithoutRetry();
    }

    @Test
    void 계약에_없는_status는_재시도_없이_DLQ에_적재한다() throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", 1024);
        payload.put("userId", userId);
        payload.put("status", "UNKNOWN");
        String eventId = UUID.randomUUID().toString();

        ReportGeneratedMessages.send(
                kafkaTemplate, userId, eventId, ReportGeneratedMessages.envelope(jsonMapper, eventId, payload));

        assertDeadLetteredWithoutRetry();
    }

    @Test
    void COMPLETED인데_reportId가_없으면_재시도_없이_DLQ에_적재한다() throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", 1024);
        payload.put("userId", userId);
        payload.put("status", "COMPLETED");
        String eventId = UUID.randomUUID().toString();

        ReportGeneratedMessages.send(
                kafkaTemplate, userId, eventId, ReportGeneratedMessages.envelope(jsonMapper, eventId, payload));

        assertDeadLetteredWithoutRetry();
    }

    private void assertDeadLetteredWithoutRetry() {
        List<ConsumerRecord<String, String>> records = dlqRecords(1);
        assertThat(records).isNotEmpty();
        assertThat(records)
                .allSatisfy(record -> assertThat(KafkaTestRecords.header(record, "X-Retry-Count"))
                        .isEqualTo("0"));
        verify(notificationService, never()).handleReportGenerated(any(), any());
    }

    private List<ConsumerRecord<String, String>> dlqRecords(int expected) {
        return KafkaTestRecords.receive(kafkaAdmin, DLQ, String.valueOf(userId), expected);
    }
}
