package com.aiinterview.aiinterviewbackend.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WithdrawalPipelineTest;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/** Kafka가 멈춘 동안 탈퇴해도 소식이 사라지지 않는지 실제 브로커를 멈춰 확인한다 (설계 문서 3-3의 2-4). */
@WithdrawalPipelineTest
class WithdrawalKafkaOutageIntegrationTest {

    @Autowired
    KafkaContainer kafka;

    @Autowired
    KafkaAckSender sender;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void Kafka가_멈춘_동안_탈퇴해도_성공하고_복구되면_면접_기록이_지워진다() throws Exception {
        TestUser leaver = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        TestUser other = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        insertSession(leaver.id(), "IN_PROGRESS", "NULL");
        Set<String> messages = new HashSet<>();
        // 앞 테스트가 남긴 소식이 있으면 그것부터 보내다 멈춰 이 회원의 소식은 시도하지 않는다.
        await().atMost(Duration.ofSeconds(10))
                .until(() ->
                        jdbcTemplate.queryForObject("SELECT COUNT(*) = 0 FROM user_withdrawn_outbox", Boolean.class));

        DockerClientFactory.instance()
                .client()
                .pauseContainerCmd(kafka.getContainerId())
                .exec();
        try {
            mockMvc.perform(post("/api/v1/users/me/withdrawal")
                            .header(HttpHeaders.AUTHORIZATION, leaver.authorization())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"currentPassword\": \"password123\"}"))
                    .andExpect(status().isNoContent());
            assertThat(count("users", "idx", leaver.id())).isZero();

            // 발행이 확인을 기다리는 동안에도 다른 주기 작업(분석 타임아웃)은 돈다.
            insertSession(other.id(), "ANALYZING", "NOW() - INTERVAL '1 hour'");
            await().atMost(Duration.ofSeconds(4))
                    .untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
                                    "SELECT status FROM interview_sessions WHERE user_idx = ?",
                                    String.class,
                                    other.id()))
                            .isEqualTo("FAILED"));

            // 다시 보내도 eventId를 포함한 본문이 같다.
            verify(sender, timeout(30_000).atLeast(2)).send(argThat(record -> {
                if (record == null || !leaver.id().toString().equals(record.key())) {
                    return false;
                }
                messages.add(record.value());
                return true;
            }));
            assertThat(messages).hasSize(1);
            assertThat(count("user_withdrawn_outbox", "user_idx", leaver.id())).isEqualTo(1);
            assertThat(count("interview_sessions", "user_idx", leaver.id())).isEqualTo(1);
        } finally {
            DockerClientFactory.instance()
                    .client()
                    .unpauseContainerCmd(kafka.getContainerId())
                    .exec();
        }

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(count("user_withdrawn_outbox", "user_idx", leaver.id())).isZero();
            assertThat(count("interview_sessions", "user_idx", leaver.id())).isZero();
        });
    }

    private void insertSession(Long userId, String status, String finishedAt) {
        jdbcTemplate.update(
                "INSERT INTO interview_sessions (user_idx, occupation, experience, status, finished_at)"
                        + " VALUES (?, 'ICT', 'NEW', ?, " + finishedAt + ")",
                userId,
                status);
    }

    private int count(String table, String column, Long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, userId);
    }
}
