package com.aiinterview.aiinterviewbackend.auth.oauth2;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 소셜 로그인 설정 ({@code app.auth.oauth2}).
 *
 * @param redirectUri 로그인 성공/실패 후 리다이렉트할 프론트엔드 주소. {@code ?code=}, {@code ?linkToken=}, {@code ?error=} 중 하나가 붙는다.
 * @param authorizationCodeTtl 일회용 코드 유효 기간
 * @param linkTokenTtl 기존 계정 비밀번호 확인을 기다리는 연결 대기 토큰 유효 기간
 */
@ConfigurationProperties("app.auth.oauth2")
public record OAuth2Properties(String redirectUri, Duration authorizationCodeTtl, Duration linkTokenTtl) {}
