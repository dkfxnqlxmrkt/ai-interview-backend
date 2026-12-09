package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.interview.application.InterviewTxService;
import com.aiinterview.aiinterviewbackend.interview.domain.AnswerSubmittedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewCompletedEvent;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalApplicationListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 도메인 이벤트가 커밋 후({@code AFTER_COMMIT})에만 리스너에 전달되는지 확인한다. AIS-19의 Kafka 발행 리스너가 이 단계에서 동작한다.
 *
 * <p>테스트 전용 빈을 추가하면 컨텍스트를 새로 띄워야 하므로, 리스너를 실행 중에 등록하고 테스트가 끝나면 제거한다.
 */
@IntegrationTest
class InterviewDomainEventIntegrationTest {

    private static final String SESSIONS = "/api/v1/interviews/sessions";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    InterviewTxService txService;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    ConfigurableApplicationContext context;

    @Autowired
    ApplicationEventMulticaster multicaster;

    final List<Object> committedEvents = new CopyOnWriteArrayList<>();
    final List<ApplicationListener<?>> listeners = List.of(
            TransactionalApplicationListener.forPayload(
                    TransactionPhase.AFTER_COMMIT, (AnswerSubmittedEvent event) -> committedEvents.add(event)),
            TransactionalApplicationListener.forPayload(
                    TransactionPhase.AFTER_COMMIT, (InterviewCompletedEvent event) -> committedEvents.add(event)));

    TestUser user;
    long sessionId;
    long qaLogId;

    @BeforeEach
    void setUp() throws Exception {
        listeners.forEach(context::addApplicationListener);
        WireMockConfiguration.server().resetAll();
        WireMockConfiguration.server()
                .stubFor(WireMock.post("/ai/v1/questions/first")
                        .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"첫 질문입니다.\"}")));
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
        String response = mockMvc.perform(post(SESSIONS)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("occupation", "ICT", "experience", "EXPERIENCED"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        sessionId = jsonMapper.readTree(response).get("sessionId").asLong();
        qaLogId = jsonMapper.readTree(response).get("question").get("qaLogId").asLong();
    }

    @AfterEach
    void tearDown() {
        listeners.forEach(multicaster::removeApplicationListener);
    }

    @Test
    void 답변_저장이_커밋되면_이벤트가_전달된다() {
        txService.submitAnswer(user.id(), sessionId, qaLogId, "답변", 30);

        assertThat(committedEvents).singleElement().isInstanceOf(AnswerSubmittedEvent.class);
    }

    @Test
    void 답변_저장이_롤백되면_이벤트가_전달되지_않는다() {
        transactionTemplate.executeWithoutResult(tx -> {
            txService.submitAnswer(user.id(), sessionId, qaLogId, "답변", 30);
            tx.setRollbackOnly();
        });

        assertThat(committedEvents).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT answer_text FROM interview_qa_logs WHERE idx = ?", String.class, qaLogId))
                .isNull();
    }

    @Test
    void 면접_종료가_커밋되면_이벤트가_전달된다() {
        txService.submitAnswer(user.id(), sessionId, qaLogId, "답변", 30);
        committedEvents.clear();

        txService.finish(user.id(), sessionId, Duration.ofMinutes(1));

        assertThat(committedEvents).singleElement().isInstanceOf(InterviewCompletedEvent.class);
    }

    @Test
    void 면접_종료가_롤백되면_이벤트가_전달되지_않고_상태도_그대로다() {
        txService.submitAnswer(user.id(), sessionId, qaLogId, "답변", 30);
        committedEvents.clear();

        transactionTemplate.executeWithoutResult(tx -> {
            txService.finish(user.id(), sessionId, Duration.ofMinutes(1));
            tx.setRollbackOnly();
        });

        assertThat(committedEvents).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM interview_sessions WHERE idx = ?", String.class, sessionId))
                .isEqualTo("IN_PROGRESS");
    }
}
