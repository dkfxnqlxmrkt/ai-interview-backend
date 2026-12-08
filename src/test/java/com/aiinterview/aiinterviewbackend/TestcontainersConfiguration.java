package com.aiinterview.aiinterviewbackend;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 테스트용 PostgreSQL(pgvector) 컨테이너 설정.
 *
 * <p>로컬 개발 환경(ai-interview-infra)과 같은 이미지를 사용하며, {@link ServiceConnection}으로
 * datasource 접속 정보가 자동 주입된다. 테스트 클래스에서 {@code @Import(TestcontainersConfiguration.class)}로
 * 사용한다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private static final DockerImageName PGVECTOR_IMAGE =
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(PGVECTOR_IMAGE);
    }
}
