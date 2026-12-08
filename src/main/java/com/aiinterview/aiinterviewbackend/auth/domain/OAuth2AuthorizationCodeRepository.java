package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OAuth2AuthorizationCodeRepository extends JpaRepository<OAuth2AuthorizationCode, Long> {

    /** 같은 코드로 동시에 교환을 요청해도 한 번만 성공하도록 행 잠금을 건다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OAuth2AuthorizationCode c join fetch c.user where c.codeHash = :codeHash")
    Optional<OAuth2AuthorizationCode> findByCodeHashForUpdate(@Param("codeHash") String codeHash);

    @Modifying
    @Query("delete from OAuth2AuthorizationCode c where c.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
