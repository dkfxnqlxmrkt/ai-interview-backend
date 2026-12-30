package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import com.aiinterview.aiinterviewbackend.user.application.WithdrawalOutbox;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * 계정 쪽 주기 작업. 스케줄링이 꺼지면 등록하지 않는다.
 *
 * <ul>
 *   <li>만료된 Refresh Token 정리: 시작할 때와 그 뒤 하루마다 (설계 문서 3-2의 1-1)
 *   <li>탈퇴 소식 발행({@link WithdrawalOutbox}): 1초마다 (설계 문서 3-3의 2-4)
 * </ul>
 *
 * <p>여러 인스턴스에서 겹쳐 실행돼도 정리는 DELETE라 무해하고 발행은 중복을 허용하므로 분산 락을 두지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.scheduling.enabled", matchIfMissing = true)
@RequiredArgsConstructor
public class AuthSchedulingConfig implements SchedulingConfigurer {

    private static final Duration CLEANUP_INTERVAL = Duration.ofDays(1);
    private static final Duration OUTBOX_INTERVAL = Duration.ofSeconds(1);

    private final TokenService tokenService;
    private final WithdrawalOutbox withdrawalOutbox;

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.addFixedDelayTask(this::deleteExpiredRefreshTokens, CLEANUP_INTERVAL);
        taskRegistrar.addFixedDelayTask(withdrawalOutbox::publishPending, OUTBOX_INTERVAL);
    }

    private void deleteExpiredRefreshTokens() {
        // shortcut: 다중 인스턴스면 중복 실행됨(DELETE라 결과는 같음), MSA(AIS-70) 때 전체 스케줄러에 분산 락 적용
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            tokenService.deleteExpired(LocalDateTime.now());
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
