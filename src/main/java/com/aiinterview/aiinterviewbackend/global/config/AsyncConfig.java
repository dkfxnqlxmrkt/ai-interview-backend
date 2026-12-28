package com.aiinterview.aiinterviewbackend.global.config;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * {@code @Async}를 켠다 (계정 찾기 인증 코드 메일 발송). Boot가 구성한 {@code applicationTaskExecutor}에서 실행된다.
 *
 * <p>스케줄링과 달리 테스트에서도 켜 둔다. 비동기 작업은 테스트의 DB 시각 조작과 겹치지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class AsyncConfig {

    /** 호출한 스레드의 MDC(traceId 등)를 비동기 작업 스레드로 넘겨 로그를 이어서 추적할 수 있게 한다. Boot가 기본 실행기에 적용한다. */
    @Bean
    TaskDecorator mdcTaskDecorator() {
        return runnable -> {
            Map<String, String> context = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> previous = MDC.getCopyOfContextMap();
                if (context != null) {
                    MDC.setContextMap(context);
                } else {
                    MDC.clear();
                }
                try {
                    runnable.run();
                } finally {
                    if (previous != null) {
                        MDC.setContextMap(previous);
                    } else {
                        MDC.clear();
                    }
                }
            };
        };
    }
}
