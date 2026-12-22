package com.aiinterview.aiinterviewbackend.user.application;

import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnection;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 사용자 정보와 소셜 연동 목록.
 *
 * @param hasPassword 일반 로그인 비밀번호(user_credentials)가 있으면 true
 * @param oauthConnections 연동일 오름차순. 연동이 없으면 빈 목록
 */
public record UserProfile(User user, boolean hasPassword, List<OAuthConnection> oauthConnections) {

    /**
     * 소셜 연동 정보. 소셜 계정 식별자(oauth2_user_id)는 담지 않는다.
     *
     * @param provider 제공자 이름 (예: GOOGLE)
     * @param connectedAt 연동한 시각
     */
    public record OAuthConnection(String provider, LocalDateTime connectedAt) {

        static OAuthConnection from(UserOAuthConnection connection) {
            return new OAuthConnection(connection.getProvider().getName(), connection.getCreatedAt());
        }
    }
}
