package com.aiinterview.aiinterviewbackend.interview.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 채점·리포트 결과를 저장하다 <b>기다리면 풀리는 DB 오류</b>(접속 불가 등)가 났을 때의 재시도 설정 ({@code app.interview.result-retry}).
 *
 * @param maxInterval 재시도 간격의 상한. 기다리는 동안 poll하지 않으므로 {@code max.poll.interval.ms}(5분)에서 처리 시간을 뺀 3분을 넘을 수 없다.
 * @param timeout 처음 실패한 때부터 재시도하는 시간. 지나면 DLQ로 보낸다.
 */
@ConfigurationProperties("app.interview.result-retry")
public record AnalysisResultRetryProperties(Duration maxInterval, Duration timeout) {

    private static final Duration MAX_INTERVAL_LIMIT = Duration.ofMinutes(3);

    public AnalysisResultRetryProperties {
        if (maxInterval == null || !maxInterval.isPositive() || maxInterval.compareTo(MAX_INTERVAL_LIMIT) > 0) {
            throw new IllegalArgumentException("app.interview.result-retry.max-interval은 0보다 크고 3분 이하여야 합니다.");
        }
        if (timeout == null || !timeout.isPositive()) {
            throw new IllegalArgumentException("app.interview.result-retry.timeout은 0보다 커야 합니다.");
        }
    }
}
