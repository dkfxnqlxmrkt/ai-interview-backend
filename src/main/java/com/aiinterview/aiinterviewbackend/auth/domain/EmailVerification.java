package com.aiinterview.aiinterviewbackend.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 이메일 인증 코드. 이메일·용도당 1행이며 코드는 해시로만 저장한다. 가입·아이디 확인·비밀번호 재설정을 마치면 삭제한다. (설계 문서 3-2의
 * 1-6, 1-8)
 *
 * <p>행은 {@link EmailVerificationRepository#insertIfAbsent}로 만들고 {@link #reissue}로 채운다.
 */
@Entity
@Table(name = "email_verifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmailVerification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @Column(nullable = false)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private VerificationPurpose purpose;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "sent_at", nullable = false)
    private LocalDateTime sentAt;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** 새 코드로 바꾸고 실패 횟수·인증 완료 상태를 버린다. */
    public void reissue(String codeHash, LocalDateTime now, LocalDateTime expiresAt) {
        this.codeHash = codeHash;
        this.sentAt = now;
        this.expiresAt = expiresAt;
        this.failedAttempts = 0;
        this.verifiedAt = null;
    }

    /** @return 다시 보낼 수 있을 때까지 남은 초(올림). 지금 보낼 수 있으면 0 */
    public long secondsUntilResend(LocalDateTime now, Duration resendInterval) {
        long millis = Duration.between(now, sentAt.plus(resendInterval)).toMillis();
        return millis <= 0 ? 0 : (millis + 999) / 1000;
    }

    public boolean isExpired(LocalDateTime now) {
        return !expiresAt.isAfter(now);
    }

    /** @return 이번 실패까지 센 실패 횟수 */
    public int recordFailure() {
        return ++failedAttempts;
    }

    public void verify(LocalDateTime now) {
        this.verifiedAt = now;
    }

    public boolean isVerifiedWithin(LocalDateTime now, Duration verifiedTtl) {
        return verifiedAt != null && now.isBefore(verifiedAt.plus(verifiedTtl));
    }
}
