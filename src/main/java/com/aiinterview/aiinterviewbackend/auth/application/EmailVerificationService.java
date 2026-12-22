package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.EmailVerification;
import com.aiinterview.aiinterviewbackend.auth.domain.EmailVerificationRepository;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입 이메일 인증 (설계 문서 3-2의 1-6). 인증을 마친 이메일만 {@link AuthService#signup}이 받는다.
 *
 * <p>인증 메일은 리포트 알림 메일 설정({@code app.notification.email.enabled})과 상관없이 항상 보낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    static final String SUBJECT = "[AI 면접] 가입 인증 코드";

    private final EmailVerificationRepository repository;
    private final UserRepository userRepository;
    private final ObjectProvider<JavaMailSender> mailSender;
    private final EmailVerificationProperties properties;

    /**
     * 새 6자리 코드를 저장하고 메일로 보낸다. 발송에 실패하면 저장도 롤백되어 바로 다시 요청할 수 있다.
     *
     * <p>shortcut: 같은 이메일의 첫 요청이 동시에 오면 한쪽이 UNIQUE 위반(500)으로 끝난다. 사용자 재시도로 충분해 막지 않는다.
     */
    @Transactional
    public void send(String email) {
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }
        LocalDateTime now = LocalDateTime.now();
        String code = SecureTokens.sixDigitCode();
        String codeHash = hash(email, code);
        LocalDateTime expiresAt = now.plus(properties.codeTtl());
        repository
                .findByEmailForUpdate(email)
                .ifPresentOrElse(
                        verification -> {
                            if (!verification.canResend(now, properties.resendInterval())) {
                                throw new BusinessException(ErrorCode.EMAIL_VERIFICATION_TOO_FREQUENT);
                            }
                            verification.reissue(codeHash, now, expiresAt);
                        },
                        () -> repository.save(new EmailVerification(email, codeHash, now, expiresAt)));
        sendMail(email, code);
    }

    /** 실패 횟수는 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다. */
    @Transactional(noRollbackFor = BusinessException.class)
    public void confirm(String email, String code) {
        EmailVerification verification = repository
                .findByEmailForUpdate(email)
                .orElseThrow(() -> new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED));
        LocalDateTime now = LocalDateTime.now();
        if (verification.isExpired(now)) {
            throw new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED);
        }
        if (verification.getFailedAttempts() >= properties.maxFailedAttempts()) {
            throw new BusinessException(ErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);
        }
        if (!MessageDigest.isEqual(
                verification.getCodeHash().getBytes(StandardCharsets.UTF_8),
                hash(email, code).getBytes(StandardCharsets.UTF_8))) {
            if (verification.recordFailure() >= properties.maxFailedAttempts()) {
                throw new BusinessException(ErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);
            }
            throw new BusinessException(ErrorCode.INVALID_VERIFICATION_CODE);
        }
        verification.verify(now);
    }

    /** 가입 트랜잭션 안에서 인증 완료를 확인하고 인증 기록을 지운다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumeVerified(String email) {
        LocalDateTime now = LocalDateTime.now();
        EmailVerification verification = repository
                .findByEmailForUpdate(email)
                .filter(v -> v.isVerifiedWithin(now, properties.verifiedTtl()))
                .orElseThrow(() -> new BusinessException(ErrorCode.EMAIL_NOT_VERIFIED));
        repository.delete(verification);
    }

    private void sendMail(String to, String code) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            log.error("Verification email skipped: JavaMailSender is not configured (MAIL_HOST).");
            throw new BusinessException(ErrorCode.EMAIL_SEND_FAILED);
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(to);
        message.setSubject(SUBJECT);
        message.setText("""
                AI 면접 회원가입 인증 코드입니다.

                인증 코드: %s

                %d분 안에 가입 화면에 입력해 주세요. 요청하지 않았다면 이 메일을 무시해 주세요.
                """.formatted(code, properties.codeTtl().toMinutes()));
        try {
            sender.send(message);
        } catch (MailException e) {
            log.error("Verification email failed.", e);
            throw new BusinessException(ErrorCode.EMAIL_SEND_FAILED);
        }
    }

    /** 6자리 코드는 경우의 수가 적어 이메일과 묶어 해시한다. */
    private static String hash(String email, String code) {
        return SecureTokens.hash(email + ":" + code);
    }
}
