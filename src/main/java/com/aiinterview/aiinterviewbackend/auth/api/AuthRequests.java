package com.aiinterview.aiinterviewbackend.auth.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 인증 API 요청 본문. */
public final class AuthRequests {

    private AuthRequests() {}

    public record Signup(
            @NotBlank @Pattern(regexp = "^[a-zA-Z0-9_]{4,50}$", message = "영문, 숫자, _ 조합 4~50자여야 합니다.")
            String loginId,

            @NotBlank @Size(min = 8, max = 64, message = "8~64자여야 합니다.")
            String password,

            @NotBlank @Size(max = 100) String name,
            @NotBlank @Email @Size(max = 255) String email) {}

    /** {@code rememberMe}(로그인 상태 유지)는 선택이며 생략하면 {@code false}다. Google 코드 교환·연결 확인도 같다. */
    public record Login(@NotBlank String loginId, @NotBlank String password, Boolean rememberMe) {}

    public record OAuth2Token(@NotBlank String code, Boolean rememberMe) {}

    public record SendEmailVerification(
            @NotBlank @Email @Size(max = 255) String email) {}

    public record ConfirmEmailVerification(
            @NotBlank @Email @Size(max = 255) String email,

            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "숫자 6자리여야 합니다.")
            String code) {}

    public record RequestLoginId(
            @NotBlank @Email @Size(max = 255) String email) {}

    public record RequestPasswordReset(
            @NotBlank @Size(max = 50) String loginId,
            @NotBlank @Email @Size(max = 255) String email) {}

    /** 아이디 찾기·비밀번호 재설정 코드 확인. 형식은 가입 인증과 같다. */
    public record ConfirmCode(
            @NotBlank @Email @Size(max = 255) String email,

            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "숫자 6자리여야 합니다.")
            String code) {}

    /** 새 비밀번호 규칙은 가입과 같다. */
    public record CompletePasswordReset(
            @NotBlank @Email @Size(max = 255) String email,

            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "숫자 6자리여야 합니다.")
            String code,

            @NotBlank @Size(min = 8, max = 64, message = "8~64자여야 합니다.")
            String newPassword) {}

    /** 새 비밀번호 규칙은 가입과 같다. */
    public record ChangePassword(
            @NotBlank String currentPassword,

            @NotBlank @Size(min = 8, max = 64, message = "8~64자여야 합니다.")
            String newPassword) {}

    /** 탈퇴 본인 확인. 비밀번호가 있는 계정은 {@code currentPassword}, 없는 계정(Google 전용)은 {@code email}이 필요하다. */
    public record Withdraw(String currentPassword, String email) {}

    public record OAuth2Link(
            @NotBlank String linkToken, @NotBlank String password, Boolean rememberMe) {}
}
