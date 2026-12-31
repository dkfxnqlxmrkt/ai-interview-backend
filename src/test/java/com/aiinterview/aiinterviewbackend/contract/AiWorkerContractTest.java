package com.aiinterview.aiinterviewbackend.contract;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.FirstQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.NextQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.QaHistoryItem;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerClient;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerProperties;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.support.Contracts;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link AiWorkerClient}가 보내는 요청이 AI Worker 계약(요청 스키마)에 맞고, 계약 예시 응답을 정상 파싱하는지 확인한다 (설계 문서 3-2의 3장).
 */
class AiWorkerContractTest {

    private static final String FIRST = "/ai/v1/questions/first";
    private static final String NEXT = "/ai/v1/questions/next";
    private static final JsonMapper JSON = JsonMapper.builder().build();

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
        client = new AiWorkerClient(
                RestClient.builder(),
                new AiWorkerProperties(server.baseUrl(), Duration.ofSeconds(2), Duration.ofSeconds(2)));
    }

    @Test
    void 첫_질문_요청은_계약에_맞고_예시_응답을_파싱한다() {
        String example = Contracts.read("ai-worker/examples/questions-first.response.json");
        server.stubFor(post(FIRST).willReturn(okJson(example)));

        GeneratedQuestion question =
                client.firstQuestion(new FirstQuestionRequest(Occupation.ICT, Experience.NEW, List.of()));

        Contracts.assertValid(Contracts.AI_FIRST_REQUEST, onlyRequestBody(FIRST));
        assertParsed(question, example);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ai-worker/examples/questions-next.response--follow-up.json",
                "ai-worker/examples/questions-next.response--main-without-knowledge.json"
            })
    void 다음_질문_요청은_계약에_맞고_예시_응답을_파싱한다(String examplePath) {
        String example = Contracts.read(examplePath);
        server.stubFor(post(NEXT).willReturn(okJson(example)));

        GeneratedQuestion question = client.nextQuestion(new NextQuestionRequest(
                1024L,
                Occupation.RND,
                Experience.EXPERIENCED,
                3,
                5,
                List.of(
                        new QaHistoryItem(1, QuestionType.MAIN, "본질문입니다.", "답변입니다."),
                        new QaHistoryItem(2, QuestionType.FOLLOW_UP, "꼬리질문입니다.", "")),
                List.of("지난 본질문입니다.")));

        Contracts.assertValid(Contracts.AI_NEXT_REQUEST, onlyRequestBody(NEXT));
        assertParsed(question, example);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "422:ai-worker/examples/error.response--invalid-input.json",
                "503:ai-worker/examples/error.response--knowledge-not-found.json"
            })
    void 계약_오류_응답은_AI_WORKER_UNAVAILABLE로_바꾼다(String statusAndExample) {
        String[] parts = statusAndExample.split(":", 2);
        server.stubFor(post(FIRST)
                .willReturn(aResponse()
                        .withStatus(Integer.parseInt(parts[0]))
                        .withHeader("Content-Type", "application/json")
                        .withBody(Contracts.read(parts[1]))));

        assertThatThrownBy(
                        () -> client.firstQuestion(new FirstQuestionRequest(Occupation.ICT, Experience.NEW, List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.AI_WORKER_UNAVAILABLE);
    }

    private static String onlyRequestBody(String path) {
        List<LoggedRequest> requests = server.findAll(postRequestedFor(urlEqualTo(path)));
        assertThat(requests).hasSize(1);
        return requests.getFirst().getBodyAsString();
    }

    private static void assertParsed(GeneratedQuestion question, String example) {
        JsonNode expected = JSON.readTree(example);
        JsonNode knowledgeId = expected.get("knowledgeId");
        JsonNode idealAnswerSummary = expected.get("idealAnswerSummary");
        assertThat(question)
                .isEqualTo(new GeneratedQuestion(
                        QuestionType.valueOf(expected.get("questionType").asString()),
                        expected.get("questionText").asString(),
                        knowledgeId.isNull() ? null : knowledgeId.asLong(),
                        idealAnswerSummary.isNull() ? null : idealAnswerSummary.asString()));
    }
}
