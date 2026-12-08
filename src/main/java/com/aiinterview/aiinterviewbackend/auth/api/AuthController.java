package com.aiinterview.aiinterviewbackend.auth.api;

import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2AuthorizationCodeService;
import com.aiinterview.aiinterviewbackend.auth.application.TokenResponse;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final TokenService tokenService;
    private final OAuth2AuthorizationCodeService authorizationCodeService;

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public SignupResponse signup(@Valid @RequestBody AuthRequests.Signup request) {
        Long userId = authService.signup(request.loginId(), request.password(), request.name(), request.email());
        return new SignupResponse(userId);
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody AuthRequests.Login request) {
        return authService.login(request.loginId(), request.password());
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody AuthRequests.Refresh request) {
        return tokenService.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody AuthRequests.Refresh request) {
        tokenService.revoke(request.refreshToken());
    }

    /** Google 로그인 성공 리다이렉트로 받은 일회용 코드를 토큰으로 교환한다. */
    @PostMapping("/oauth2/token")
    public TokenResponse exchangeOAuth2Code(@Valid @RequestBody AuthRequests.OAuth2Token request) {
        return authorizationCodeService.exchange(request.code());
    }

    public record SignupResponse(Long userId) {}
}
