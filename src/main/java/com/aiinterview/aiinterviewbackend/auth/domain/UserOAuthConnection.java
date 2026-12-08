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

/** 사용자와 소셜 계정의 연결. 사용자당 제공자별 1개, 소셜 계정당 사용자 1명. */
@Entity
@Table(name = "user_oauth_connections")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserOAuthConnection {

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

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public UserOAuthConnection(User user, OAuth2Provider provider, String oauth2UserId) {
        this.user = user;
        this.provider = provider;
        this.oauth2UserId = oauth2UserId;
        this.createdAt = LocalDateTime.now();
    }
}
