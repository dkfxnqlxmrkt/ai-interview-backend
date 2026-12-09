package com.aiinterview.aiinterviewbackend.admin.application;

import com.aiinterview.aiinterviewbackend.auth.domain.UserCredential;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 관리자용 사용자 정보.
 *
 * @param loginId 일반 로그인 아이디. 소셜 로그인만 사용하는 사용자는 null
 * @param locked 현재 잠금 여부 (자동 해제 시간이 지났으면 false)
 * @param lockedAt 잠긴 시각. 잠겨 있을 때만 값이 있다.
 */
public record AdminUserResponse(
        Long userId,
        String name,
        String email,
        String role,
        String loginId,
        boolean locked,
        LocalDateTime lockedAt,
        LocalDateTime createdAt) {

    static AdminUserResponse of(User user, UserCredential credential, LocalDateTime now, Duration lockDuration) {
        boolean locked = credential != null && credential.isLocked(now, lockDuration);
        return new AdminUserResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole().name(),
                credential == null ? null : credential.getLoginId(),
                locked,
                locked ? credential.getLockedAt() : null,
                user.getCreatedAt());
    }
}
