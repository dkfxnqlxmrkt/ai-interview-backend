package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LoginService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2UserInfo;
import com.aiinterview.aiinterviewbackend.auth.oauth2.OAuth2LoginSuccessHandler;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class OAuth2LoginIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    OAuth2LoginService loginService;

    @Autowired
    OAuth2LoginSuccessHandler successHandler;

    @Autowired
    AuthService authService;

    @Test
    void 구글_로그인_시작시_구글_인가_페이지로_리다이렉트한다() throws Exception {
        String location = mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andReturn()
                .getResponse()
                .getRedirectedUrl();

        assertThat(location)
                .startsWith("https://accounts.google.com/o/oauth2/v2/auth")
                .contains("client_id=test-client-id")
                .contains("scope=openid%20profile%20email");
    }

    @Test
    void 처음_로그인하면_사용자를_만들고_다시_로그인하면_같은_사용자다() {
        OAuth2UserInfo info = googleUser(uniqueEmail(), true);

        User first = loginService.loginOrRegister(info);
        User second = loginService.loginOrRegister(info);

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(first.getEmail()).isEqualTo(info.email());
    }

    @Test
    void 같은_이메일의_기존_사용자가_있고_이메일이_인증되었으면_연결한다() {
        String email = uniqueEmail();
        Long existingUserId = authService.signup(uniqueLoginId(), "password123", "기존회원", email);

        User user = loginService.loginOrRegister(googleUser(email, true));

        assertThat(user.getId()).isEqualTo(existingUserId);
    }

    @Test
    void 같은_이메일의_기존_사용자가_있지만_이메일이_미인증이면_거부한다() {
        String email = uniqueEmail();
        authService.signup(uniqueLoginId(), "password123", "기존회원", email);

        assertThatThrownBy(() -> loginService.loginOrRegister(googleUser(email, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.OAUTH2_EMAIL_NOT_VERIFIED);
    }

    @Test
    void 로그인_성공시_일회용_코드로_리다이렉트하고_코드는_한번만_토큰으로_교환된다() throws Exception {
        String email = uniqueEmail();
        MockHttpServletResponse response = new MockHttpServletResponse();
        successHandler.onAuthenticationSuccess(new MockHttpServletRequest(), response, oidcAuthentication(email));

        String redirect = response.getRedirectedUrl();
        assertThat(redirect).startsWith("http://localhost:5173/oauth2/callback?code=");
        String code = UriComponentsBuilder.fromUriString(redirect)
                .build()
                .getQueryParams()
                .getFirst("code");

        exchange(code)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.refreshToken").isString());

        exchange(code)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_AUTHORIZATION_CODE"));
    }

    @Test
    void 연결이_거부되면_에러_코드로_리다이렉트한다() throws Exception {
        String email = uniqueEmail();
        authService.signup(uniqueLoginId(), "password123", "기존회원", email);
        MockHttpServletResponse response = new MockHttpServletResponse();

        successHandler.onAuthenticationSuccess(
                new MockHttpServletRequest(), response, oidcAuthentication(email, false));

        assertThat(response.getRedirectedUrl())
                .isEqualTo("http://localhost:5173/oauth2/callback?error=OAUTH2_EMAIL_NOT_VERIFIED");
    }

    private org.springframework.test.web.servlet.ResultActions exchange(String code) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/oauth2/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("code", code))));
    }

    private OAuth2AuthenticationToken oidcAuthentication(String email) {
        return oidcAuthentication(email, true);
    }

    private OAuth2AuthenticationToken oidcAuthentication(String email, boolean emailVerified) {
        Instant now = Instant.now();
        OidcIdToken idToken = new OidcIdToken(
                "id-token",
                now,
                now.plusSeconds(60),
                Map.of(
                        "sub",
                        "google-" + UUID.randomUUID(),
                        "email",
                        email,
                        "email_verified",
                        emailVerified,
                        "name",
                        "구글사용자"));
        DefaultOidcUser user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), idToken);
        return new OAuth2AuthenticationToken(user, user.getAuthorities(), "google");
    }

    private OAuth2UserInfo googleUser(String email, boolean emailVerified) {
        return new OAuth2UserInfo("GOOGLE", "google-" + UUID.randomUUID(), email, emailVerified, "구글사용자");
    }

    private static String uniqueEmail() {
        return "g_" + UUID.randomUUID().toString().substring(0, 12) + "@gmail.com";
    }

    private static String uniqueLoginId() {
        return "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
