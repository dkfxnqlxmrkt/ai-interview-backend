package com.aiinterview.aiinterviewbackend.user.api;

import com.aiinterview.aiinterviewbackend.auth.api.AuthRequests;
import com.aiinterview.aiinterviewbackend.auth.api.RefreshTokenCookies;
import com.aiinterview.aiinterviewbackend.auth.application.AuthService;
import com.aiinterview.aiinterviewbackend.user.application.UserProfile;
import com.aiinterview.aiinterviewbackend.user.application.UserService;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final AuthService authService;
    private final RefreshTokenCookies cookies;

    @GetMapping
    public UserResponse getMe(@AuthenticationPrincipal Jwt jwt) {
        return UserResponse.from(userService.getProfile(userId(jwt)));
    }

    /** JSON Merge Patch(RFC 7396): 없는 항목은 유지, null은 삭제(name은 필수라 null이면 400) */
    @PatchMapping
    public UserResponse updateMe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateRequest request) {
        return UserResponse.from(userService.updateProfile(
                userId(jwt), request.name(), request.phoneNumber(), request.birthDate(), request.gender()));
    }

    /** 비밀번호 변경. 바꾸면 Refresh Token이 모두 폐기되어 다시 로그인해야 하므로 쿠키도 지운다. (Confluence 3-2 문서 1-8) */
    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AuthRequests.ChangePassword request,
            HttpServletResponse response) {
        authService.changePassword(userId(jwt), request.currentPassword(), request.newPassword());
        cookies.clear(response);
    }

    /** 회원 탈퇴. 계정은 바로 지우고, 면접 기록은 Kafka {@code user.withdrawn}으로 이어서 지운다. (Confluence 3-2 문서 1-9) */
    @PostMapping("/withdrawal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody AuthRequests.Withdraw request,
            HttpServletResponse response) {
        authService.withdraw(userId(jwt), request.currentPassword(), request.email());
        cookies.clear(response);
    }

    private Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }

    /**
     * 내 정보 수정 요청. JSON Merge Patch(RFC 7396) 의미를 따른다. (Confluence 3-2 문서 1-5)
     *
     * <p>필드마다 세 상태다. Jackson은 요청에 있는 필드의 세터만 부르므로 세터가 그 차이를 만든다.
     *
     * <ul>
     *   <li>{@code null}: 요청에 없음(세터가 불리지 않음) → 유지
     *   <li>{@code Optional.empty()}: JSON {@code null}을 보냄 → 삭제. {@code name}은 필수라 {@code @NotNull}로 400
     *   <li>{@code Optional.of(값)}: 그 값으로 변경
     * </ul>
     *
     * <p>제약은 Optional 안의 값에 걸리고, 비어 있으면 null로 검사한다. 오류의 field는 필드 이름(예: name) 그대로다.
     */
    public static class UpdateRequest {

        private Optional<@NotNull @Size(min = 1, max = 100) String> name;

        private Optional<@Pattern(regexp = "^[0-9-]{9,20}$", message = "숫자와 -로 9~20자여야 합니다.") String> phoneNumber;

        private Optional<@Past LocalDate> birthDate;

        private Optional<@Pattern(regexp = "^[MF]$", message = "M 또는 F여야 합니다.") String> gender;

        public void setName(String name) {
            this.name = Optional.ofNullable(name);
        }

        public void setPhoneNumber(String phoneNumber) {
            this.phoneNumber = Optional.ofNullable(phoneNumber);
        }

        public void setBirthDate(LocalDate birthDate) {
            this.birthDate = Optional.ofNullable(birthDate);
        }

        public void setGender(String gender) {
            this.gender = Optional.ofNullable(gender);
        }

        /** null=유지, 값=변경 (empty는 검증에서 400) */
        public Optional<String> name() {
            return name;
        }

        /** null=유지, Optional.empty()=삭제, 값=변경 */
        public Optional<String> phoneNumber() {
            return phoneNumber;
        }

        /** null=유지, Optional.empty()=삭제, 값=변경 */
        public Optional<LocalDate> birthDate() {
            return birthDate;
        }

        /** null=유지, Optional.empty()=삭제, 값=변경 */
        public Optional<String> gender() {
            return gender;
        }
    }

    /**
     * @param hasPassword 일반 로그인 비밀번호가 있으면 true. Google로만 가입한 계정은 false(비밀번호 변경 메뉴를 숨긴다)
     * @param oauthConnections 소셜 연동 목록. 연동일 오름차순, 없으면 빈 배열
     */
    public record UserResponse(
            Long userId,
            String name,
            String email,
            String phoneNumber,
            LocalDate birthDate,
            String gender,
            String role,
            LocalDateTime createdAt,
            boolean hasPassword,
            List<UserProfile.OAuthConnection> oauthConnections) {

        static UserResponse from(UserProfile profile) {
            User user = profile.user();
            return new UserResponse(
                    user.getId(),
                    user.getName(),
                    user.getEmail(),
                    user.getPhoneNumber(),
                    user.getBirthDate(),
                    user.getGender(),
                    user.getRole().name(),
                    user.getCreatedAt(),
                    profile.hasPassword(),
                    profile.oauthConnections());
        }
    }
}
