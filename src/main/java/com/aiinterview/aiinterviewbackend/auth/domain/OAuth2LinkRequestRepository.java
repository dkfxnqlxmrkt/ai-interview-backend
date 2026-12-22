package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OAuth2LinkRequestRepository extends JpaRepository<OAuth2LinkRequest, Long> {

    /** 같은 토큰으로 동시에 확인을 요청해도 한 번만 연결되도록 행 잠금을 건다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OAuth2LinkRequest r join fetch r.user join fetch r.provider where r.tokenHash = :tokenHash")
    Optional<OAuth2LinkRequest> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("delete from OAuth2LinkRequest r where r.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
