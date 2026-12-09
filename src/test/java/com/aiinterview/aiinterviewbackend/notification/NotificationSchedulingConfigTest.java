package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.aiinterview.aiinterviewbackend.global.config.SchedulingConfig;
import com.aiinterview.aiinterviewbackend.notification.application.NotificationProperties;
import com.aiinterview.aiinterviewbackend.notification.application.NotificationSchedulingConfig;
import com.aiinterview.aiinterviewbackend.notification.application.SseEmitterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 통합 테스트는 스케줄링을 끄므로, 켜졌을 때 하트비트가 주기 작업으로 등록되는지 따로 확인한다. */
class NotificationSchedulingConfigTest {

    final SseEmitterRegistry registry = mock(SseEmitterRegistry.class);

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class, NotificationSchedulingConfig.class)
            .withBean(SseEmitterRegistry.class, () -> registry)
            .withBean(
                    NotificationProperties.class,
                    () -> new NotificationProperties(
                            "notification-sender",
                            new NotificationProperties.Sse(Duration.ofMinutes(30), Duration.ofMillis(50)),
                            new NotificationProperties.Email(false, null, Duration.ofSeconds(1))));

    @Test
    void 스케줄링이_켜져_있으면_하트비트를_주기적으로_보낸다() {
        runner.run(context -> await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> verify(registry, atLeast(2)).sendHeartbeat()));
    }

    @Test
    void 스케줄링을_끄면_하트비트를_등록하지_않는다() {
        runner.withPropertyValues("app.scheduling.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(NotificationSchedulingConfig.class));
    }
}
