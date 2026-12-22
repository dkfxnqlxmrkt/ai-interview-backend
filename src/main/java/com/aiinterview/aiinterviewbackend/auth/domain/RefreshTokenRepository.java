package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    /** 같은 토큰으로 동시에 재발급을 요청해도 한 번만 교체되도록 행 잠금을 건다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t join fetch t.user where t.tokenHash = :tokenHash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.user.id = :userId and t.revokedAt is null")
    int revokeAllByUserId(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    /** 재발급으로 이 토큰에서 나온 토큰들. */
    List<RefreshToken> findByParent(RefreshToken parent);

    /** 같은 직전 토큰에서 나온 토큰(형제)을 모두 폐기한다. 로그아웃이 유예 재발급으로 갈라진 토큰까지 끝내도록 쓴다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.parent = :parent and t.revokedAt is null")
    int revokeAllByParent(@Param("parent") RefreshToken parent, @Param("now") LocalDateTime now);

    /** 미사용 만료가 지난 토큰을 지운다. 폐기됐지만 만료 전인 토큰은 재사용 탐지에 쓰므로 남긴다. */
    @Modifying
    @Query("delete from RefreshToken t where t.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
