package com.aiinterview.aiinterviewbackend.auth.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserOAuthConnectionRepository extends JpaRepository<UserOAuthConnection, Long> {

    @EntityGraph(attributePaths = "user")
    Optional<UserOAuthConnection> findByProviderAndOauth2UserId(OAuth2Provider provider, String oauth2UserId);

    boolean existsByUserIdAndProvider(Long userId, OAuth2Provider provider);
}
