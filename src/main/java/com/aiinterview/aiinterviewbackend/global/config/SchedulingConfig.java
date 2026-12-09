package com.aiinterview.aiinterviewbackend.global.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 주기 작업(SSE 하트비트, 분석 타임아웃 처리)을 켠다. {@code app.scheduling.enabled=false}면 꺼진다.
 *
 * <p>통합 테스트는 끈다. 테스트가 DB 시각을 과거로 바꾸는 도중에 주기 작업이 세션 상태를 바꾸면 결과가 흔들리기 때문이다. 주기 작업의 로직은 서비스를
 * 직접 호출해 테스트한다. 각 기능의 주기 작업은 {@code SchedulingConfigurer}로 등록한다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.scheduling.enabled", matchIfMissing = true)
@EnableScheduling
public class SchedulingConfig {}
