package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Long> {

    /**
     * 이메일 행이 없으면 빈 행(바로 재발송 가능한 발송 시각)을 만든다. 같은 이메일의 첫 요청이 동시에 오면 뒤 요청은 앞 트랜잭션이 끝날 때까지
     * 기다렸다가 아무것도 하지 않으므로, 이어지는 {@link #findByEmailForUpdate}가 앞 요청의 결과를 본다.
     */
    @Modifying
    @Query(value = """
            INSERT INTO email_verifications (email, code_hash, expires_at, sent_at)
            VALUES (:email, '', NOW(), TIMESTAMP '1970-01-01')
            ON CONFLICT (email) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("email") String email);

    /** 같은 이메일로 동시에 코드를 입력해도 실패 횟수가 빠짐없이 쌓이도록 행 잠금을 건다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from EmailVerification v where v.email = :email")
    Optional<EmailVerification> findByEmailForUpdate(@Param("email") String email);
}
