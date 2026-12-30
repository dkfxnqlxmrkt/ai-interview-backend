package com.aiinterview.aiinterviewbackend.support;

import com.aiinterview.aiinterviewbackend.TestcontainersConfiguration;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * DB(Testcontainers), AI Worker·계정 서비스 대역(WireMock), MockMvc를 사용하는 통합 테스트용 메타 애노테이션.
 *
 * <p>설정이 같은 테스트 클래스끼리 Spring 컨텍스트와 컨테이너를 재사용한다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, WireMockConfiguration.class, AccountStub.class})
public @interface IntegrationTest {}
