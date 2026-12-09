package com.aiinterview.aiinterviewbackend.interview;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.support.TestUsers.TestUser;
import com.aiinterview.aiinterviewbackend.support.WireMockConfiguration;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** 최대 문항 수를 설정값만 바꿔 조정할 수 있는지 확인한다. (설정이 달라 별도 컨텍스트를 띄운다) */
@IntegrationTest
@TestPropertySource(properties = "app.interview.max-questions=2")
class InterviewMaxQuestionsIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    WireMockServer aiWorker = WireMockConfiguration.server();

    TestUser user;

    @BeforeEach
    void setUp() throws Exception {
        aiWorker.resetAll();
        aiWorker.stubFor(WireMock.post("/ai/v1/questions/first")
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"첫 질문\"}")));
        aiWorker.stubFor(WireMock.post("/ai/v1/questions/next")
                .willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \"다음 질문\"}")));
        user = TestUsers.signupAndLogin(mockMvc, jsonMapper, jdbcTemplate);
    }

    @Test
    void 설정한_최대_문항_수가_응답과_상한에_함께_적용된다() throws Exception {
        String body = mockMvc.perform(post("/api/v1/interviews/sessions")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"occupation\": \"BM\", \"experience\": \"NEW\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.maxQuestions").value(2))
                .andReturn()
                .getResponse()
                .getContentAsString();
        long sessionId = jsonMapper.readTree(body).get("sessionId").asLong();

        answer(sessionId, 1);
        nextQuestion(sessionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.step").value(2));
        aiWorker.verify(postRequestedFor(urlEqualTo("/ai/v1/questions/next"))
                .withRequestBody(equalToJson("{\"maxQuestions\": 2}", true, true)));

        answer(sessionId, 2);
        nextQuestion(sessionId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QUESTION_LIMIT_REACHED"));
    }

    private void answer(long sessionId, int step) {
        jdbcTemplate.update(
                "UPDATE interview_qa_logs SET answer_text = '답변' WHERE session_idx = ? AND step = ?", sessionId, step);
    }

    private ResultActions nextQuestion(long sessionId) throws Exception {
        return mockMvc.perform(post("/api/v1/interviews/sessions/{sessionId}/questions/next", sessionId)
                .header(HttpHeaders.AUTHORIZATION, user.authorization()));
    }
}
