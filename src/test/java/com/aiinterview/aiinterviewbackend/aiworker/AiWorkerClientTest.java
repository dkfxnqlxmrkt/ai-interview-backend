package com.aiinterview.aiinterviewbackend.aiworker;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.FirstQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

class AiWorkerClientTest {

    private static final String PATH = "/ai/v1/questions/first";
    private static final FirstQuestionRequest REQUEST =
            new FirstQuestionRequest(Occupation.ICT, Experience.NEW, List.of("지난 본질문입니다."));

    static WireMockServer server = new WireMockServer(options().dynamicPort());

    AiWorkerClient client;

    @BeforeAll
    static void startServer() {
        server.start();
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    @BeforeEach
    void setUp() {
        server.resetAll();
        client = clientFor(server.baseUrl());
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void 질문을_받고_traceId를_헤더로_전달한다() {
        MDC.put(TraceIdFilter.MDC_KEY, "trace-abc");
        server.stubFor(post(PATH).willReturn(okJson("""
                        {"questionType": "MAIN", "questionText": "자기소개를 해 주세요.", "knowledgeId": 8812,
                         "idealAnswerSummary": "강점을 사례로 설명한다."}
                        """)));

        GeneratedQuestion question = client.firstQuestion(REQUEST);

        assertThat(question)
                .isEqualTo(new GeneratedQuestion(QuestionType.MAIN, "자기소개를 해 주세요.", 8812L, "강점을 사례로 설명한다."));
        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withHeader(TraceIdFilter.HEADER, equalTo("trace-abc"))
                .withRequestBody(equalToJson("""
                        {"occupation": "ICT", "experience": "NEW", "previousQuestions": ["지난 본질문입니다."]}
                        """)));
    }

    @Test
    void 근거_지식이_없으면_knowledgeId는_null() {
        server.stubFor(post(PATH).willReturn(okJson("{\"questionType\": \"FOLLOW_UP\", \"questionText\": \"왜요?\"}")));

        assertThat(client.firstQuestion(REQUEST).knowledgeId()).isNull();
    }

    @Test
    void 응답이_제한_시간을_넘으면_AI_WORKER_TIMEOUT() {
        server.stubFor(post(PATH).willReturn(okJson("{}").withFixedDelay(1500)));

        assertErrorCode(ErrorCode.AI_WORKER_TIMEOUT);
    }

    @Test
    void 서버_오류_응답은_AI_WORKER_UNAVAILABLE() {
        server.stubFor(post(PATH).willReturn(aResponse().withStatus(500)));

        assertErrorCode(ErrorCode.AI_WORKER_UNAVAILABLE);
    }

    @Test
    void 클라이언트_오류_응답도_AI_WORKER_UNAVAILABLE() {
        server.stubFor(post(PATH).willReturn(aResponse().withStatus(422)));

        assertErrorCode(ErrorCode.AI_WORKER_UNAVAILABLE);
    }

    @Test
    void 질문_내용이_없는_응답은_AI_WORKER_UNAVAILABLE() {
        server.stubFor(post(PATH).willReturn(okJson("{\"questionType\": \"MAIN\", \"questionText\": \" \"}")));

        assertErrorCode(ErrorCode.AI_WORKER_UNAVAILABLE);
    }

    @Test
    void 연결할_수_없으면_AI_WORKER_UNAVAILABLE() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        client = clientFor("http://localhost:" + closedPort);

        assertErrorCode(ErrorCode.AI_WORKER_UNAVAILABLE);
    }

    private void assertErrorCode(ErrorCode expected) {
        assertThatThrownBy(() -> client.firstQuestion(REQUEST))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }

    private AiWorkerClient clientFor(String baseUrl) {
        return new AiWorkerClient(
                RestClient.builder(), new AiWorkerProperties(baseUrl, Duration.ofSeconds(2), Duration.ofSeconds(1)));
    }
}
