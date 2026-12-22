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

    public record Login(@NotBlank String loginId, @NotBlank String password) {}

    public record Refresh(@NotBlank String refreshToken) {}

    public record OAuth2Token(@NotBlank String code) {}

    public record SendEmailVerification(
            @NotBlank @Email @Size(max = 255) String email) {}

    public record ConfirmEmailVerification(
            @NotBlank @Email @Size(max = 255) String email,

            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "숫자 6자리여야 합니다.")
            String code) {}

    public record OAuth2Link(
            @NotBlank String linkToken, @NotBlank String password) {}
}
