package com.aiinterview.aiinterviewbackend.user;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LoginService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2UserInfo;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class UserApiIntegrationTest {

    private static final String LOCAL_DATE_TIME = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    AuthService authService;

    @Autowired
    OAuth2LoginService oauth2LoginService;

    @Autowired
    TokenService tokenService;

    @Test
    void 일반_가입_사용자는_소셜_연동_목록이_빈_배열이다() throws Exception {
        String loginId = uniqueLoginId();
        authService.signup(loginId, "password123", "테스터", loginId + "@example.com");
        String token = bearer(authService.login(loginId, "password123").accessToken());

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oauthConnections").isArray())
                .andExpect(jsonPath("$.oauthConnections").isEmpty());
    }

    @Test
    void 구글_연동_사용자는_제공자와_연동일이_보이고_소셜_계정_식별자는_보이지_않는다() throws Exception {
        User user = oauth2LoginService.loginOrRegister(googleUser(uniqueEmail()));
        String token = bearer(tokenService.issue(user).accessToken());

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oauthConnections.length()").value(1))
                .andExpect(jsonPath("$.oauthConnections[0].provider").value("GOOGLE"))
                .andExpect(jsonPath("$.oauthConnections[0].connectedAt").value(matchesPattern(LOCAL_DATE_TIME)))
                .andExpect(jsonPath("$.oauthConnections[0].oauth2UserId").doesNotExist())
                .andExpect(jsonPath("$.oauthConnections[0].providerUserId").doesNotExist())
                .andExpect(jsonPath("$..oauth2UserId").isEmpty());
    }

    @Test
    void 일반_가입_후_구글을_연결하면_연동_정보가_보인다() throws Exception {
        String loginId = uniqueLoginId();
        String email = uniqueEmail();
        authService.signup(loginId, "password123", "기존회원", email);
        oauth2LoginService.loginOrRegister(googleUser(email));
        String token = bearer(authService.login(loginId, "password123").accessToken());

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oauthConnections.length()").value(1))
                .andExpect(jsonPath("$.oauthConnections[0].provider").value("GOOGLE"));
    }

    @Test
    void 내_정보_수정_응답에도_소셜_연동_목록이_포함된다() throws Exception {
        User user = oauth2LoginService.loginOrRegister(googleUser(uniqueEmail()));
        String token = bearer(tokenService.issue(user).accessToken());

        mockMvc.perform(patch("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("name", "새이름"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("새이름"))
                .andExpect(jsonPath("$.oauthConnections.length()").value(1))
                .andExpect(jsonPath("$.oauthConnections[0].provider").value("GOOGLE"))
                .andExpect(jsonPath("$.oauthConnections[0].connectedAt").value(matchesPattern(LOCAL_DATE_TIME)));
    }

    private OAuth2UserInfo googleUser(String email) {
        return new OAuth2UserInfo("GOOGLE", "google-" + UUID.randomUUID(), email, true, "구글사용자");
    }

    private static String bearer(String accessToken) {
        return "Bearer " + accessToken;
    }

    private static String uniqueEmail() {
        return "g_" + UUID.randomUUID().toString().substring(0, 12) + "@gmail.com";
    }

    private static String uniqueLoginId() {
        return "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
