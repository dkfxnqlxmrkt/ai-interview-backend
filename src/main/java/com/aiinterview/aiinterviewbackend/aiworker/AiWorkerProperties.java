package com.aiinterview.aiinterviewbackend.aiworker;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI Worker(FastAPI) 내부 API 호출 설정 ({@code app.ai-worker}). 설계 문서 3-2의 3장.
 *
 * @param baseUrl AI Worker 주소 (k3s ClusterIP Service)
 * @param connectTimeout 연결 시간 제한. 초과하면 503 AI_WORKER_UNAVAILABLE
 * @param readTimeout 응답 시간 제한. 초과하면 504 AI_WORKER_TIMEOUT
 */
@ConfigurationProperties("app.ai-worker")
public record AiWorkerProperties(String baseUrl, Duration connectTimeout, Duration readTimeout) {

    public AiWorkerProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("app.ai-worker.base-url이 필요합니다.");
        }
        if (connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()) {
            throw new IllegalArgumentException("app.ai-worker.connect-timeout은 0보다 커야 합니다.");
        }
        if (readTimeout == null || readTimeout.isNegative() || readTimeout.isZero()) {
            throw new IllegalArgumentException("app.ai-worker.read-timeout은 0보다 커야 합니다.");
        }
    }
}
