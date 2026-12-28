package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** 분석 타임아웃 세션 정리를 {@code app.interview.analysis-timeout-check-interval}마다 실행한다. 스케줄링이 꺼지면 등록하지 않는다. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.scheduling.enabled", matchIfMissing = true)
@RequiredArgsConstructor
public class InterviewSchedulingConfig implements SchedulingConfigurer {

    private final AnalysisTimeoutService analysisTimeoutService;
    private final InterviewProperties properties;

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.addFixedDelayTask(this::failTimedOutSessions, properties.analysisTimeoutCheckInterval());
    }

    /** 실행마다 traceId를 새로 붙여 한 번의 정리와 그로 인한 이벤트 발행·알림 로그를 묶어 볼 수 있게 한다. */
    private void failTimedOutSessions() {
        MDC.put(TraceIdFilter.MDC_KEY, TraceIdFilter.newTraceId());
        try {
            analysisTimeoutService.failTimedOutSessions(LocalDateTime.now());
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
    }
}
