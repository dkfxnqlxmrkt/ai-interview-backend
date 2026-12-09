package com.aiinterview.aiinterviewbackend.notification.application;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** SSE 하트비트를 {@code app.notification.sse.heartbeat-interval}마다 보낸다. 스케줄링이 꺼지면 등록하지 않는다. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.scheduling.enabled", matchIfMissing = true)
@RequiredArgsConstructor
public class NotificationSchedulingConfig implements SchedulingConfigurer {

    private final SseEmitterRegistry registry;
    private final NotificationProperties properties;

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.addFixedRateTask(registry::sendHeartbeat, properties.sse().heartbeatInterval());
    }
}
