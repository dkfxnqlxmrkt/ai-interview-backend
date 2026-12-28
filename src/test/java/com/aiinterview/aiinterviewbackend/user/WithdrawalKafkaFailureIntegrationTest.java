package com.aiinterview.aiinterviewbackend.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** {@code user.withdrawn} 발행이 실패해도 탈퇴는 성공하는지 확인한다. {@code KafkaTemplate}을 바꾸므로 컨텍스트를 따로 띄운다. */
@IntegrationTest
@TestPropertySource(properties = "app.notification.consumer-group=notification-sender-withdrawal-failure-test")
class WithdrawalKafkaFailureIntegrationTest {

    @MockitoBean
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    UserRepository userRepository;

    @Test
    void Kafka_발행이_실패해도_탈퇴는_204이고_계정이_지워진다() throws Exception {
        when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenThrow(new KafkaException("simulated failure"));
        TestUser user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);

        mockMvc.perform(post("/api/v1/users/me/withdrawal")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\": \"password123\"}"))
                .andExpect(status().isNoContent());

        verify(kafkaTemplate)
                .send(argThat((ProducerRecord<String, String> record) -> "user.withdrawn".equals(record.topic())));
        assertThat(userRepository.existsById(user.id())).isFalse();
    }
}
