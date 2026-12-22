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

    /** 재발급으로 이 토큰을 만든 직전 토큰. 로그인으로 발급했거나 직전 토큰이 정리됐으면 null이다. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_idx")
    private RefreshToken parent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public RefreshToken(
            User user,
            String tokenHash,
            boolean rememberMe,
            LocalDateTime expiresAt,
            LocalDateTime maxExpiresAt,
            RefreshToken parent) {
        this.user = user;
        this.parent = parent;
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

    public void revoke(LocalDateTime now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }
}
