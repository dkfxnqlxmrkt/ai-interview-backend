package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LoginResult;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LoginService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2UserInfo;
import com.aiinterview.aiinterviewbackend.auth.oauth2.OAuth2LoginSuccessHandler;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.support.RefreshCookies;
import com.aiinterview.aiinterviewbackend.support.TestUsers;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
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

    @Autowired
    JdbcTemplate jdbcTemplate;

    private static final String PASSWORD = "password123";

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

        User first = loginService.loginOrRegister(info).user();
        User second = loginService.loginOrRegister(info).user();

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(first.getEmail()).isEqualTo(info.email());
    }

    @Test
    void 이메일이_미인증인_구글_계정으로는_신규_가입하지_않는다() {
        String email = uniqueEmail();

        assertThatThrownBy(() -> loginService.loginOrRegister(googleUser(email, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.OAUTH2_EMAIL_NOT_VERIFIED);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email))
                .isZero();
    }

    @Test
    void 같은_이메일의_기존_사용자가_있고_Gmail이면_바로_연결한다() {
        String email = uniqueEmail();
        Long existingUserId = signup(uniqueLoginId(), email);

        OAuth2LoginResult result = loginService.loginOrRegister(googleUser(email, true));

        assertThat(result.linkToken()).isNull();
        assertThat(result.user().getId()).isEqualTo(existingUserId);
    }

    @Test
    void 같은_이메일의_기존_사용자가_있고_회사용_계정이면_바로_연결한다() {
        String email = uniqueEmail("company.co.kr");
        Long existingUserId = signup(uniqueLoginId(), email);

        OAuth2LoginResult result = loginService.loginOrRegister(
                new OAuth2UserInfo("GOOGLE", "google-" + UUID.randomUUID(), email, true, "회사원", "company.co.kr"));

        assertThat(result.user().getId()).isEqualTo(existingUserId);
    }

    @Test
    void 같은_이메일의_기존_사용자가_있지만_이메일이_미인증이면_거부한다() {
        String email = uniqueEmail();
        signup(uniqueLoginId(), email);

        assertThatThrownBy(() -> loginService.loginOrRegister(googleUser(email, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.OAUTH2_EMAIL_NOT_VERIFIED);
    }

    @Test
    void Gmail_회사용이_아닌_이메일은_기존_계정_비밀번호가_맞아야_연결되고_이후에는_다시_묻지_않는다() throws Exception {
        String email = uniqueEmail("naver.com");
        Long existingUserId = signup(uniqueLoginId(), email);
        OAuth2UserInfo info = googleUser(email, true);

        OAuth2LoginResult pending = loginService.loginOrRegister(info);
        assertThat(pending.user()).isNull();
        assertThat(pending.linkToken()).isNotBlank();
        assertThat(connectionCount(existingUserId)).isZero();

        link(pending.linkToken(), "wrong-password")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        assertThat(connectionCount(existingUserId)).isZero();

        link(pending.linkToken(), PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(cookie().exists(RefreshTokenCookies.NAME));
        assertThat(connectionCount(existingUserId)).isOne();

        // 연결한 토큰은 다시 쓸 수 없고, 같은 Google 계정의 다음 로그인은 바로 된다.
        link(pending.linkToken(), PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_OAUTH2_LINK_TOKEN"));
        OAuth2LoginResult again = loginService.loginOrRegister(info);
        assertThat(again.linkToken()).isNull();
        assertThat(again.user().getId()).isEqualTo(existingUserId);
    }

    @Test
    void 만료된_연결_대기_토큰은_비밀번호가_맞아도_거절한다() throws Exception {
        String email = uniqueEmail("naver.com");
        Long existingUserId = signup(uniqueLoginId(), email);
        String linkToken = loginService.loginOrRegister(googleUser(email, true)).linkToken();
        jdbcTemplate.update(
                "UPDATE oauth2_link_requests SET expires_at = NOW() - INTERVAL '1 second' WHERE user_idx = ?",
                existingUserId);

        link(linkToken, PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_OAUTH2_LINK_TOKEN"));
        assertThat(connectionCount(existingUserId)).isZero();
    }

    @Test
    void 연결_확인의_비밀번호_실패는_로그인_잠금_횟수로_센다() throws Exception {
        String email = uniqueEmail("naver.com");
        signup(uniqueLoginId(), email);
        String linkToken = loginService.loginOrRegister(googleUser(email, true)).linkToken();

        for (int i = 0; i < 4; i++) {
            link(linkToken, "wrong-password").andExpect(status().isUnauthorized());
        }
        link(linkToken, "wrong-password")
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
        link(linkToken, PASSWORD).andExpect(status().isLocked());
    }

    @Test
    void 비밀번호_확인이_필요하면_연결_대기_토큰으로_리다이렉트한다() throws Exception {
        String email = uniqueEmail("naver.com");
        signup(uniqueLoginId(), email);
        MockHttpServletResponse response = new MockHttpServletResponse();

        successHandler.onAuthenticationSuccess(new MockHttpServletRequest(), response, oidcAuthentication(email));

        String redirect = response.getRedirectedUrl();
        assertThat(redirect).startsWith("http://localhost:5173/oauth2/callback?linkToken=");
        String linkToken = UriComponentsBuilder.fromUriString(redirect)
                .build()
                .getQueryParams()
                .getFirst("linkToken");
        link(linkToken, PASSWORD).andExpect(status().isOk());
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
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(cookie().exists(RefreshTokenCookies.NAME));

        exchange(code)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_AUTHORIZATION_CODE"));
    }

    @Test
    void 코드_교환에_rememberMe를_전달하면_로그인_상태_유지_토큰을_발급한다() throws Exception {
        String rememberCode = redirectParam(oidcAuthentication(uniqueEmail()), "code");
        assertThat(rememberMe(exchangeRefreshToken(rememberCode, true))).isTrue();

        String sessionCode = redirectParam(oidcAuthentication(uniqueEmail()), "code");
        assertThat(rememberMe(exchangeRefreshToken(sessionCode, false))).isFalse();
    }

    @Test
    void 연결_확인에_rememberMe를_전달하면_로그인_상태_유지_토큰을_발급한다() throws Exception {
        String email = uniqueEmail("naver.com");
        signup(uniqueLoginId(), email);
        String linkToken = redirectParam(oidcAuthentication(email), "linkToken");

        assertThat(rememberMe(linkRefreshToken(linkToken, true))).isTrue();
    }

    @Test
    void 연결이_거부되면_에러_코드로_리다이렉트한다() throws Exception {
        String email = uniqueEmail();
        signup(uniqueLoginId(), email);
        MockHttpServletResponse response = new MockHttpServletResponse();

        successHandler.onAuthenticationSuccess(
                new MockHttpServletRequest(), response, oidcAuthentication(email, false));

        assertThat(response.getRedirectedUrl())
                .isEqualTo("http://localhost:5173/oauth2/callback?error=OAUTH2_EMAIL_NOT_VERIFIED");
    }

    private Long signup(String loginId, String email) {
        TestUsers.markEmailVerified(jdbcTemplate, email);
        return authService.signup(loginId, PASSWORD, "기존회원", email);
    }

    private long connectionCount(Long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_oauth_connections WHERE user_idx = ?", Long.class, userId);
    }

    private org.springframework.test.web.servlet.ResultActions link(String linkToken, String password)
            throws Exception {
        return mockMvc.perform(post("/api/v1/auth/oauth2/link")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("linkToken", linkToken, "password", password))));
    }

    private String linkRefreshToken(String linkToken, boolean rememberMe) throws Exception {
        MvcResult body = mockMvc.perform(post("/api/v1/auth/oauth2/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(
                                Map.of("linkToken", linkToken, "password", PASSWORD, "rememberMe", rememberMe))))
                .andExpect(status().isOk())
                .andReturn();
        return RefreshCookies.value(body);
    }

    private org.springframework.test.web.servlet.ResultActions exchange(String code) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/oauth2/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("code", code))));
    }

    private String exchangeRefreshToken(String code, boolean rememberMe) throws Exception {
        MvcResult body = mockMvc.perform(post("/api/v1/auth/oauth2/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("code", code, "rememberMe", rememberMe))))
                .andExpect(status().isOk())
                .andReturn();
        return RefreshCookies.value(body);
    }

    private boolean rememberMe(String refreshToken) {
        return jdbcTemplate.queryForObject(
                "SELECT remember_me FROM refresh_tokens WHERE token_hash = encode(sha256(convert_to(?, 'UTF8')), 'hex')",
                Boolean.class,
                refreshToken);
    }

    private String redirectParam(OAuth2AuthenticationToken authentication, String name) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        successHandler.onAuthenticationSuccess(new MockHttpServletRequest(), response, authentication);
        return UriComponentsBuilder.fromUriString(response.getRedirectedUrl())
                .build()
                .getQueryParams()
                .getFirst(name);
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
        return new OAuth2UserInfo("GOOGLE", "google-" + UUID.randomUUID(), email, emailVerified, "구글사용자", null);
    }

    private static String uniqueEmail() {
        return uniqueEmail("gmail.com");
    }

    private static String uniqueEmail(String domain) {
        return "g_" + UUID.randomUUID().toString().substring(0, 12) + "@" + domain;
    }

    private static String uniqueLoginId() {
        return "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
