package com.aiinterview.aiinterviewbackend.auth.oauth2;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/** 소셜 로그인 실패(사용자 취소, 제공자 오류 등) 시 프론트엔드로 {@code ?error=OAUTH2_LOGIN_FAILED}를 붙여 리다이렉트한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuth2LoginFailureHandler implements AuthenticationFailureHandler {

    static final String ERROR_CODE = "OAUTH2_LOGIN_FAILED";

    private final OAuth2Properties properties;

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
        log.info("OAuth2 login failed: {}", exception.getMessage());
        String target = UriComponentsBuilder.fromUriString(properties.redirectUri())
                .queryParam("error", ERROR_CODE)
                .build()
                .toUriString();
        response.sendRedirect(target);
    }
}
