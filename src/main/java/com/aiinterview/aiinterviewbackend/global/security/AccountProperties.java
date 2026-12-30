package com.aiinterview.aiinterviewbackend.global.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 계정 서비스의 공개키(JWKS) 조회 설정 ({@code app.account}). 설계 문서 3-2의 1-1.
 *
 * @param baseUrl 계정 서비스 주소 (k3s ClusterIP Service)
 * @param connectTimeout 연결 시간 제한
 * @param readTimeout 응답 시간 제한
 * @param jwksRefreshInterval 공개키를 새로 받는 간격
 * @param jwksOutageTolerance 공개키를 받지 못할 때 마지막으로 받은 키를 더 쓰는 시간
 */
@ConfigurationProperties("app.account")
public record AccountProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        Duration jwksRefreshInterval,
        Duration jwksOutageTolerance) {}
