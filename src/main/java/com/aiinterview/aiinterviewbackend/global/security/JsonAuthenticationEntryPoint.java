package com.aiinterview.aiinterviewbackend.global.security;

import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.global.error.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

/** 인증 실패 시 401 공통 에러 응답. 토큰이 있으나 잘못된 경우 {@code INVALID_TOKEN}, 없으면 {@code UNAUTHORIZED}. */
@Component
@RequiredArgsConstructor
public class JsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ErrorResponseWriter errorResponseWriter;

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException {
        ErrorCode errorCode =
                authException instanceof InvalidBearerTokenException ? ErrorCode.INVALID_TOKEN : ErrorCode.UNAUTHORIZED;
        errorResponseWriter.write(request, response, errorCode);
    }
}
