package com.aiinterview.aiinterviewbackend.auth.domain;

import com.aiinterview.aiinterviewbackend.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 발급한 Refresh Token. 원문은 저장하지 않고 SHA-256 해시만 저장한다. */
@Entity
@Table(name = "refresh_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_idx", nullable = false)
    private User user;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    /** 로그인할 때 고른 로그인 상태 유지 여부. 재발급하면 새 토큰이 이어받는다. */
    @Column(name = "remember_me", nullable = false)
    private boolean rememberMe;

    /** 미사용 만료. 항상 {@link #maxExpiresAt} 이하다. */
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** 로그인 시각 + 최대 유지 시간. 재발급해도 늘어나지 않고 새 토큰에 그대로 복사한다. */
    @Column(name = "max_expires_at", nullable = false)
    private LocalDateTime maxExpiresAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    /** 재발급으로 교체한 다음 토큰. 재발급 외의 사유로 폐기됐거나 다음 토큰이 정리됐으면 null이다. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replaced_by_idx")
    private RefreshToken replacedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public RefreshToken(
            User user, String tokenHash, boolean rememberMe, LocalDateTime expiresAt, LocalDateTime maxExpiresAt) {
        this.user = user;
        this.tokenHash = tokenHash;
        this.rememberMe = rememberMe;
        this.expiresAt = expiresAt;
        this.maxExpiresAt = maxExpiresAt;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public boolean isExpired(LocalDateTime now) {
        return !expiresAt.isAfter(now) || !maxExpiresAt.isAfter(now);
    }

    /** 재발급(rotation)으로 폐기하고 다음 토큰을 기록한다. */
    public void replaceWith(RefreshToken next, LocalDateTime now) {
        revoke(now);
        replacedBy = next;
    }

    /**
     * 재발급으로 교체된 직후라 다시 받아도 재사용으로 보지 않는지. 동시에 보낸 재발급 요청이 겹치는 경우를 위한 것이다.
     * 다음 토큰도 이미 폐기됐으면(두 단계 이전 토큰, 로그아웃 등) 유예하지 않는다.
     */
    public boolean isInReuseGrace(LocalDateTime now, Duration grace) {
        return replacedBy != null && !replacedBy.isRevoked() && !now.isAfter(revokedAt.plus(grace));
    }

    public void revoke(LocalDateTime now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }
}
