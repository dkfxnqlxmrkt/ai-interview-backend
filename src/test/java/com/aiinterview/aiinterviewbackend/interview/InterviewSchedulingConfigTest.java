package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aiinterview.aiinterviewbackend.global.config.SchedulingConfig;
import com.aiinterview.aiinterviewbackend.global.kafka.EventOutbox;
import com.aiinterview.aiinterviewbackend.interview.application.AnalysisTimeoutService;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewProperties;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewSchedulingConfig;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 통합 테스트는 스케줄링을 끄므로, 켜졌을 때 분석 타임아웃 정리가 주기 작업으로 등록되는지 따로 확인한다. */
class InterviewSchedulingConfigTest {

    final AnalysisTimeoutService service = mock(AnalysisTimeoutService.class);
    final EventOutbox eventOutbox = mock(EventOutbox.class);
    final List<String> traceIds = new CopyOnWriteArrayList<>();

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class, InterviewSchedulingConfig.class)
            .withBean(AnalysisTimeoutService.class, () -> service)
            .withBean(EventOutbox.class, () -> eventOutbox)
            .withBean(
                    InterviewProperties.class,
                    () -> new InterviewProperties(
                            5,
                            Duration.ofHours(24),
                            Duration.ofSeconds(90),
                            Duration.ofMinutes(1),
                            Duration.ofMinutes(10),
                            Duration.ofMillis(50),
                            false));

    @Test
    void 스케줄링이_켜져_있으면_실행마다_새_traceId로_주기적으로_정리한다() {
        when(service.failTimedOutSessions(any(LocalDateTime.class))).thenAnswer(invocation -> {
            traceIds.add(MDC.get("traceId"));
            return 0;
        });

        runner.run(context -> await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(traceIds).hasSizeGreaterThanOrEqualTo(2)));

        assertThat(traceIds).doesNotContainNull().doesNotHaveDuplicates();
    }

    @Test
    void 새_흐름이_꺼져_있어도_아웃박스를_1초마다_발행한다() {
        runner.run(context -> verify(eventOutbox, timeout(5_000).atLeast(2)).publishPending());
    }

    @Test
    void 스케줄링을_끄면_등록하지_않는다() {
        runner.withPropertyValues("app.scheduling.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(InterviewSchedulingConfig.class));
    }
}
