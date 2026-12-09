package com.aiinterview.aiinterviewbackend.aiworker;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.FirstQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.NextQuestionRequest;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * AI Worker 내부 동기 API 클라이언트 (설계 문서 3-2의 3장).
 *
 * <p>DB 트랜잭션 밖에서 호출한다. 재시도하지 않으며, 실패는 아래처럼 {@link BusinessException}으로 바꾼다.
 *
 * <ul>
 *   <li>응답 시간 초과 → 504 {@code AI_WORKER_TIMEOUT}
 *   <li>연결 실패·연결 시간 초과, 4xx·5xx 응답, 계약과 다른 응답 → 503 {@code AI_WORKER_UNAVAILABLE}
 * </ul>
 */
@Slf4j
@Component
public class AiWorkerClient {

    private static final String FIRST_QUESTION_PATH = "/ai/v1/questions/first";
    private static final String NEXT_QUESTION_PATH = "/ai/v1/questions/next";

    private final RestClient restClient;

    public AiWorkerClient(RestClient.Builder builder, AiWorkerProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = builder.clone()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .requestInterceptor((request, body, execution) -> {
                    String traceId = MDC.get(TraceIdFilter.MDC_KEY);
                    if (traceId != null) {
                        request.getHeaders().set(TraceIdFilter.HEADER, traceId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    public GeneratedQuestion firstQuestion(FirstQuestionRequest request) {
        return post(FIRST_QUESTION_PATH, request);
    }

    public GeneratedQuestion nextQuestion(NextQuestionRequest request) {
        return post(NEXT_QUESTION_PATH, request);
    }

    private GeneratedQuestion post(String path, Object request) {
        GeneratedQuestion response;
        try {
            response = restClient.post().uri(path).body(request).retrieve().body(GeneratedQuestion.class);
        } catch (RestClientResponseException e) {
            log.error(
                    "AI Worker error response: path={}, status={}",
                    path,
                    e.getStatusCode().value());
            throw new BusinessException(ErrorCode.AI_WORKER_UNAVAILABLE);
        } catch (RestClientException e) {
            if (isReadTimeout(e)) {
                log.warn("AI Worker timeout: path={}", path);
                throw new BusinessException(ErrorCode.AI_WORKER_TIMEOUT);
            }
            log.error("AI Worker call failed: path={}", path, e);
            throw new BusinessException(ErrorCode.AI_WORKER_UNAVAILABLE);
        }
        if (response == null
                || response.questionType() == null
                || response.questionText() == null
                || response.questionText().isBlank()) {
            log.error("AI Worker invalid response: path={}, response={}", path, response);
            throw new BusinessException(ErrorCode.AI_WORKER_UNAVAILABLE);
        }
        return response;
    }

    /** 연결 시간 초과({@link HttpConnectTimeoutException})는 응답 지연이 아니라 연결 실패로 본다. */
    private boolean isReadTimeout(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException) {
                return false;
            }
            if (cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
