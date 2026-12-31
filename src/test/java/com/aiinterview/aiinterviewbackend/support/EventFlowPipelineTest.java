package com.aiinterview.aiinterviewbackend.support;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaAckSender;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 새 이벤트 흐름(설계 문서 3-3의 7장)을 켜고 결과 Consumer까지 실제로 도는 통합 테스트. 아웃박스 발행은 주기 작업이라 테스트가 직접 부른다.
 *
 * <p>끈 상태의 테스트는 Consumer가 켜져 있는 {@link WithdrawalPipelineTest}를 쓴다. {@link KafkaAckSender}는 실제로 보내는 spy라 발행 실패를
 * 만들 수 있다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@IntegrationTest
@TestPropertySource(
        properties = {
            "spring.kafka.listener.auto-startup=true",
            "app.interview.event-flow-enabled=true",
            "app.interview.result-retry.max-interval=500ms",
            "app.interview.result-retry.timeout=6s"
        })
@MockitoSpyBean(types = KafkaAckSender.class)
public @interface EventFlowPipelineTest {}
