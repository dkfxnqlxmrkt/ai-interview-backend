package com.aiinterview.aiinterviewbackend.auth.api;

import com.aiinterview.aiinterviewbackend.auth.application.AccountRecoveryService;
import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.auth.application.EmailVerificationService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2AuthorizationCodeService;
import com.aiinterview.aiinterviewbackend.auth.application.OAuth2LinkService;
import com.aiinterview.aiinterviewbackend.auth.application.TokenResponse;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CookieValue;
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
    private final EmailVerificationService emailVerificationService;
    private final OAuth2LinkService linkService;
    private final AccountRecoveryService accountRecoveryService;
    private final RefreshTokenCookies cookies;

    /** 가입 인증 코드(6자리)를 메일로 보낸다. */
    @PostMapping("/email-verifications")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendEmailVerification(@Valid @RequestBody AuthRequests.SendEmailVerification request) {
        emailVerificationService.send(request.email());
    }

    @PostMapping("/email-verifications/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmEmailVerification(@Valid @RequestBody AuthRequests.ConfirmEmailVerification request) {
        emailVerificationService.confirm(request.email(), request.code());
    }

    /** 아이디 찾기 코드 요청. 가입하지 않은 이메일도 같은 응답이다(메일만 보내지 않음). */
    @PostMapping("/login-id-recovery")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void requestLoginId(@Valid @RequestBody AuthRequests.RequestLoginId request) {
        accountRecoveryService.requestLoginId(request.email());
    }

    @PostMapping("/login-id-recovery/confirm")
    public AccountRecoveryService.LoginIdResult confirmLoginId(@Valid @RequestBody AuthRequests.ConfirmCode request) {
        return accountRecoveryService.confirmLoginId(request.email(), request.code());
    }

    /** 비밀번호 재설정 코드 요청. 아이디·이메일이 같은 계정이 아니어도 같은 응답이다(메일만 보내지 않음). */
    @PostMapping("/password-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void requestPasswordReset(@Valid @RequestBody AuthRequests.RequestPasswordReset request) {
        accountRecoveryService.requestPasswordReset(request.loginId(), request.email());
    }

    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmPasswordReset(@Valid @RequestBody AuthRequests.ConfirmCode request) {
        accountRecoveryService.confirmPasswordReset(request.email(), request.code());
    }

    @PostMapping("/password-reset/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void completePasswordReset(@Valid @RequestBody AuthRequests.CompletePasswordReset request) {
        accountRecoveryService.completePasswordReset(request.email(), request.code(), request.newPassword());
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public SignupResponse signup(@Valid @RequestBody AuthRequests.Signup request) {
        Long userId = authService.signup(request.loginId(), request.password(), request.name(), request.email());
        return new SignupResponse(userId);
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody AuthRequests.Login request, HttpServletResponse response) {
        return cookies.write(
                response,
                authService.login(request.loginId(), request.password(), Boolean.TRUE.equals(request.rememberMe())));
    }

    /** 본문 없이 Refresh Token 쿠키로 재발급한다. 쿠키가 없거나 무효면 401 INVALID_TOKEN. */
    @PostMapping("/refresh")
    public TokenResponse refresh(
            @CookieValue(name = RefreshTokenCookies.NAME, required = false) String refreshToken,
            HttpServletResponse response) {
        return cookies.write(response, tokenService.refresh(refreshToken));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(
            @CookieValue(name = RefreshTokenCookies.NAME, required = false) String refreshToken,
            HttpServletResponse response) {
        tokenService.revoke(refreshToken);
        cookies.clear(response);
    }

    /** Google 로그인 성공 리다이렉트로 받은 일회용 코드를 토큰으로 교환한다. */
    @PostMapping("/oauth2/token")
    public TokenResponse exchangeOAuth2Code(
            @Valid @RequestBody AuthRequests.OAuth2Token request, HttpServletResponse response) {
        return cookies.write(
                response, authorizationCodeService.exchange(request.code(), Boolean.TRUE.equals(request.rememberMe())));
    }

    /** Google 로그인 리다이렉트로 받은 연결 대기 토큰과 기존 계정 비밀번호로 Google 계정을 연결하고 토큰을 발급한다. */
    @PostMapping("/oauth2/link")
    public TokenResponse linkOAuth2(@Valid @RequestBody AuthRequests.OAuth2Link request, HttpServletResponse response) {
        return cookies.write(
                response,
                linkService.confirm(
                        request.linkToken(), request.password(), Boolean.TRUE.equals(request.rememberMe())));
    }

    public record SignupResponse(Long userId) {}
}
