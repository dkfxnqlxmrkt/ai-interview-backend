package com.aiinterview.aiinterviewbackend.auth.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 가입 이메일 인증 설정 ({@code app.auth.email-verification}). 정책은 설계 문서 3-2의 1-6.
 *
 * @param codeTtl 코드 유효 시간
 * @param maxFailedAttempts 코드 하나에 허용하는 입력 실패 횟수. 이 횟수에 도달하면 새 코드를 받아야 한다
 * @param resendInterval 같은 이메일로 다시 보낼 수 있는 간격
 * @param verifiedTtl 인증을 마친 뒤 가입할 수 있는 시간
 * @param from 인증 메일 보낸 사람 주소. 비어 있어도 기동은 막지 않는다(gitops base가 {@code MAIL_FROM=}을 넣는다). 그때는 발송이 실패한다
 */
@ConfigurationProperties("app.auth.email-verification")
public record EmailVerificationProperties(
        Duration codeTtl, int maxFailedAttempts, Duration resendInterval, Duration verifiedTtl, String from) {

    public EmailVerificationProperties {
        if (codeTtl == null || !codeTtl.isPositive() || verifiedTtl == null || !verifiedTtl.isPositive()) {
            throw new IllegalArgumentException("app.auth.email-verification.code-ttl·verified-ttl은 0보다 커야 합니다.");
        }
        if (resendInterval == null || resendInterval.isNegative()) {
            throw new IllegalArgumentException("app.auth.email-verification.resend-interval은 0 이상이어야 합니다.");
        }
        if (maxFailedAttempts < 1) {
            throw new IllegalArgumentException("app.auth.email-verification.max-failed-attempts는 1 이상이어야 합니다.");
        }
    }
}
