package com.aiinterview.aiinterviewbackend.user.api;

import com.aiinterview.aiinterviewbackend.user.application.UserProfile;
import com.aiinterview.aiinterviewbackend.user.application.UserService;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping
    public UserResponse getMe(@AuthenticationPrincipal Jwt jwt) {
        return UserResponse.from(userService.getProfile(userId(jwt)));
    }

    /** 전달한 항목만 수정한다. (null인 항목은 유지) */
    @PatchMapping
    public UserResponse updateMe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateRequest request) {
        return UserResponse.from(userService.updateProfile(
                userId(jwt), request.name(), request.phoneNumber(), request.birthDate(), request.gender()));
    }

    private Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }

    public record UpdateRequest(
            @Size(min = 1, max = 100) String name,

            @Pattern(regexp = "^[0-9-]{9,20}$", message = "숫자와 -로 9~20자여야 합니다.")
            String phoneNumber,

            @Past LocalDate birthDate,
            @Size(max = 10) String gender) {}

    /** @param oauthConnections 소셜 연동 목록. 연동일 오름차순, 없으면 빈 배열 */
    public record UserResponse(
            Long userId,
            String name,
            String email,
            String phoneNumber,
            LocalDate birthDate,
            String gender,
            String role,
            LocalDateTime createdAt,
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
                    profile.oauthConnections());
        }
    }
}
