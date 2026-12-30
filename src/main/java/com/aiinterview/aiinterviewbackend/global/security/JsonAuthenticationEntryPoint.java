package com.aiinterview.aiinterviewbackend.global.security;

import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.global.error.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

/**
 * 인증 실패 시 공통 에러 응답. 토큰이 있으나 잘못된 경우 401 {@code INVALID_TOKEN}, 없으면 401 {@code UNAUTHORIZED}.
 *
 * <p>JWKS를 받지 못해 토큰을 확인할 수 없으면 500이다. 401로 답하면 화면이 멀쩡한 토큰을 버리고 로그아웃할 수 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ErrorResponseWriter errorResponseWriter;

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException {
        errorResponseWriter.write(request, response, errorCode(authException));
    }

    private static ErrorCode errorCode(AuthenticationException ex) {
        if (ex instanceof AuthenticationServiceException) {
            log.error("Access token could not be verified", ex);
            return ErrorCode.INTERNAL_ERROR;
        }
        return ex instanceof InvalidBearerTokenException ? ErrorCode.INVALID_TOKEN : ErrorCode.UNAUTHORIZED;
    }
}
