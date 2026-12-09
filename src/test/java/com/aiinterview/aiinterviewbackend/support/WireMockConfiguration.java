package com.aiinterview.aiinterviewbackend.support;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * AI Worker 내부 API를 대신하는 WireMock 서버. 테스트 JVM 전체가 서버 하나를 공유한다.
 *
 * <p>테스트에서는 {@link #server()}로 스텁을 등록하고, 각 테스트 시작 시 {@code resetAll()}로 비운다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class WireMockConfiguration {

    private static final WireMockServer SERVER = new WireMockServer(options().dynamicPort());

    static {
        SERVER.start();
        Runtime.getRuntime().addShutdownHook(new Thread(SERVER::stop));
    }

    public static WireMockServer server() {
        return SERVER;
    }

    @Bean
    DynamicPropertyRegistrar aiWorkerProperties() {
        return registry -> registry.add("app.ai-worker.base-url", SERVER::baseUrl);
    }
}
