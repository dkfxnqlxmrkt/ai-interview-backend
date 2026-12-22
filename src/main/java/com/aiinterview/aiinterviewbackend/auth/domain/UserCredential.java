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
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 일반(아이디/비밀번호) 로그인 자격 증명. 비밀번호는 인코딩된 값만 저장한다. */
@Entity
@Table(name = "user_credentials")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserCredential {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_idx", nullable = false)
    private User user;

    @Column(name = "login_id", nullable = false, unique = true, length = 50)
    private String loginId;

    @Column(nullable = false)
    private String password;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** 일반 로그인 연속 실패 횟수 */
    @Column(name = "failed_login_count", nullable = false)
    private int failedLoginCount;

    /** 잠긴 시각. null이면 잠기지 않은 상태 */
    @Column(name = "locked_at")
    private LocalDateTime lockedAt;

    public UserCredential(User user, String loginId, String encodedPassword) {
        this.user = user;
        this.loginId = loginId;
        this.password = encodedPassword;
        this.updatedAt = LocalDateTime.now();
    }

    /** 잠금 후 {@code lockDuration}이 지나지 않았으면 잠긴 상태다. */
    public boolean isLocked(LocalDateTime now, Duration lockDuration) {
        return lockedAt != null && now.isBefore(lockedAt.plus(lockDuration));
    }

    /** 잠금 시간이 지난 잠금을 해제한다. (자동 해제) */
    public boolean releaseExpiredLock(LocalDateTime now, Duration lockDuration) {
        if (lockedAt == null || isLocked(now, lockDuration)) {
            return false;
        }
        unlock();
        return true;
    }

    /**
     * 로그인 실패를 기록하고, 연속 실패 횟수가 {@code maxFailedAttempts}에 도달하면 잠근다.
     *
     * @return 이번 실패로 잠겼으면 true
     */
    public boolean recordLoginFailure(LocalDateTime now, int maxFailedAttempts) {
        failedLoginCount++;
        if (failedLoginCount >= maxFailedAttempts) {
            lockedAt = now;
            return true;
        }
        return false;
    }

    public void recordLoginSuccess() {
        failedLoginCount = 0;
    }

    /** 인코딩된 새 비밀번호로 바꾼다. */
    public void changePassword(String encodedPassword, LocalDateTime now) {
        this.password = encodedPassword;
        this.updatedAt = now;
    }

    public void unlock() {
        failedLoginCount = 0;
        lockedAt = null;
    }
}
