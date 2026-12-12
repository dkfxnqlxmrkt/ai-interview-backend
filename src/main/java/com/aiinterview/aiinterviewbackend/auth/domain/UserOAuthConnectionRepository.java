package com.aiinterview.aiinterviewbackend.auth.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserOAuthConnectionRepository extends JpaRepository<UserOAuthConnection, Long> {

    @EntityGraph(attributePaths = "user")
    Optional<UserOAuthConnection> findByProviderAndOauth2UserId(OAuth2Provider provider, String oauth2UserId);

    boolean existsByUserIdAndProvider(Long userId, OAuth2Provider provider);

    /** 사용자의 소셜 연동 목록. 제공자를 함께 읽는다(fetch join). 연동일 오름차순. */
    @Query("""
            select c from UserOAuthConnection c
            join fetch c.provider
            where c.user.id = :userId
            order by c.createdAt asc, c.id asc
            """)
    List<UserOAuthConnection> findAllWithProviderByUserId(@Param("userId") Long userId);
}
