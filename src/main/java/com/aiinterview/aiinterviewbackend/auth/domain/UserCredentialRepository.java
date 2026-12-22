package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserCredentialRepository extends JpaRepository<UserCredential, Long> {

    /** 같은 아이디로 동시에 로그인에 실패해도 실패 횟수가 빠짐없이 쌓이도록 행 잠금을 건다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from UserCredential c join fetch c.user where c.loginId = :loginId")
    Optional<UserCredential> findByLoginIdForUpdate(@Param("loginId") String loginId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from UserCredential c where c.user.id = :userId")
    Optional<UserCredential> findByUserIdForUpdate(@Param("userId") Long userId);

    @Query("select c from UserCredential c where c.user.id in :userIds")
    List<UserCredential> findAllByUserIds(@Param("userIds") Collection<Long> userIds);

    boolean existsByLoginId(String loginId);

    boolean existsByUserId(Long userId);

    @Query("select c from UserCredential c join fetch c.user where c.loginId = :loginId")
    Optional<UserCredential> findByLoginId(@Param("loginId") String loginId);

    @Query("select c from UserCredential c where c.user.id = :userId")
    Optional<UserCredential> findByUserId(@Param("userId") Long userId);
}
