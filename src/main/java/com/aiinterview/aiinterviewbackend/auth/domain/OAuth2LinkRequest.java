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

/** 기존 계정 비밀번호 확인을 기다리는 소셜 계정 연결 요청. 토큰은 해시로만 저장한다. (설계 문서 3-2의 1-7) */
@Entity
@Table(name = "oauth2_link_requests")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OAuth2LinkRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_idx", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_idx", nullable = false)
    private OAuth2Provider provider;

    @Column(name = "oauth2_user_id", nullable = false)
    private String oauth2UserId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public OAuth2LinkRequest(
            User user, OAuth2Provider provider, String oauth2UserId, String tokenHash, LocalDateTime expiresAt) {
        this.user = user;
        this.provider = provider;
        this.oauth2UserId = oauth2UserId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isExpired(LocalDateTime now) {
        return !expiresAt.isAfter(now);
    }
}
