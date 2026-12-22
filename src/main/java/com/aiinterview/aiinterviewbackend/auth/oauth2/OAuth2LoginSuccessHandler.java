package com.aiinterview.aiinterviewbackend.auth.oauth2;

import com.aiinterview.aiinterviewbackend.auth.application.OAuth2AuthorizationCodeService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LoginResult;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LoginService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2UserInfo;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 소셜 로그인 성공 시 사용자를 연결하고, 프론트엔드로 일회용 코드를 붙여 리다이렉트한다.
 *
 * <p>성공: {@code {redirectUri}?code=...}, 기존 계정 비밀번호 확인 필요: {@code {redirectUri}?linkToken=...}, 실패: {@code
 * {redirectUri}?error={ErrorCode}}
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuth2LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final OAuth2LoginService loginService;
    private final OAuth2AuthorizationCodeService codeService;
    private final OAuth2Properties properties;

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException {
        // 인증 상태는 JWT로만 유지하므로 OAuth2 인가 요청에 쓰인 세션을 정리한다.
        invalidateSession(request);

        String target;
        try {
            OAuth2LoginResult result =
                    loginService.loginOrRegister(toUserInfo((OAuth2AuthenticationToken) authentication));
            target = result.linkToken() != null
                    ? redirectUri("linkToken", result.linkToken())
                    : redirectUri("code", codeService.create(result.user()));
        } catch (BusinessException e) {
            log.info("OAuth2 login rejected: {}", e.getErrorCode());
            target = redirectUri("error", e.getErrorCode().name());
        }
        response.sendRedirect(target);
    }

    static OAuth2UserInfo toUserInfo(OAuth2AuthenticationToken token) {
        String provider = token.getAuthorizedClientRegistrationId().toUpperCase(Locale.ROOT);
        OAuth2User principal = token.getPrincipal();
        if (principal instanceof OidcUser oidcUser) {
            return new OAuth2UserInfo(
                    provider,
                    oidcUser.getSubject(),
                    oidcUser.getEmail(),
                    Boolean.TRUE.equals(oidcUser.getEmailVerified()),
                    oidcUser.getFullName(),
                    oidcUser.getClaimAsString("hd"));
        }
        return new OAuth2UserInfo(
                provider,
                principal.getName(),
                principal.getAttribute("email"),
                Boolean.TRUE.equals(principal.getAttribute("email_verified")),
                principal.getAttribute("name"),
                principal.getAttribute("hd"));
    }

    private String redirectUri(String param, String value) {
        return UriComponentsBuilder.fromUriString(properties.redirectUri())
                .queryParam(param, value)
                .build()
                .encode()
                .toUriString();
    }

    private void invalidateSession(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }
}
