package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.EmailVerification;
import com.aiinterview.aiinterviewbackend.auth.domain.EmailVerificationRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.VerificationPurpose;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.global.error.RetryAfterException;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 이메일 인증 코드 (설계 문서 3-2의 1-6 가입, 1-8 아이디 찾기·비밀번호 재설정). 코드는 용도별로 따로 저장한다.
 *
 * <p>인증 메일은 리포트 알림 메일 설정({@code app.notification.email.enabled})과 상관없이 항상 보낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private final EmailVerificationRepository repository;
    private final UserRepository userRepository;
    private final ObjectProvider<JavaMailSender> mailSender;
    private final EmailVerificationProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    /** 아이디 찾기·비밀번호 재설정 코드 메일. 커밋 후 비동기로 보낸다. */
    record MailRequested(VerificationPurpose purpose, String email, String code) {}

    /** 가입 인증 코드를 메일로 보낸다. 발송에 실패하면 저장도 롤백되어 바로 다시 요청할 수 있다. */
    @Transactional
    public void send(String email) {
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }
        sendMail(VerificationPurpose.SIGNUP, email, issue(VerificationPurpose.SIGNUP, email));
    }

    /**
     * 새 6자리 코드를 저장하고 돌려준다. 재발송 간격 안이면 429다.
     *
     * <p>같은 이메일·용도의 요청은 행 잠금으로 한 줄로 세운다. 동시에 와도 코드는 한 번만 바뀌고 나머지는 재발송 간격 위반(429)이다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(VerificationPurpose purpose, String email) {
        repository.insertIfAbsent(email, purpose.name());
        EmailVerification verification =
                repository.findForUpdate(email, purpose).orElseThrow();
        // 잠금을 기다리는 동안 앞 요청이 보냈을 수 있으므로 잠근 뒤 시각으로 판단한다.
        LocalDateTime now = LocalDateTime.now();
        long retryAfter = verification.secondsUntilResend(now, properties.resendInterval());
        if (retryAfter > 0) {
            throw new RetryAfterException(ErrorCode.EMAIL_VERIFICATION_TOO_FREQUENT, retryAfter);
        }
        String code = SecureTokens.sixDigitCode();
        verification.reissue(hash(email, code), now, now.plus(properties.codeTtl()));
        return code;
    }

    /**
     * 커밋한 뒤 비동기로 코드 메일을 보낸다. 발송 실패는 로그로만 남기고 응답을 바꾸지 않는다. 응답이 바뀌면 메일을 보낸 경우(가입한 이메일)만 달라져
     * 가입 여부가 드러난다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sendAfterCommit(VerificationPurpose purpose, String email, String code) {
        eventPublisher.publishEvent(new MailRequested(purpose, email, code));
    }

    @Async
    @TransactionalEventListener
    public void onMailRequested(MailRequested event) {
        try {
            sendMail(event.purpose(), event.email(), event.code());
        } catch (BusinessException e) {
            // sendMail이 원인을 ERROR로 남겼다.
        }
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public void confirm(String email, String code) {
        confirm(VerificationPurpose.SIGNUP, email, code);
    }

    /**
     * 코드를 확인하고 인증 완료로 기록한다. 실패 횟수는 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다(호출자
     * 트랜잭션도 같아야 한다).
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public EmailVerification confirm(VerificationPurpose purpose, String email, String code) {
        EmailVerification verification = repository
                .findForUpdate(email, purpose)
                .orElseThrow(() -> new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED));
        LocalDateTime now = LocalDateTime.now();
        if (verification.isExpired(now)) {
            throw new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED);
        }
        checkCode(verification, email, code);
        verification.verify(now);
        return verification;
    }

    /** 가입 트랜잭션 안에서 인증 완료를 확인하고 인증 기록을 지운다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumeVerified(String email) {
        LocalDateTime now = LocalDateTime.now();
        EmailVerification verification = repository
                .findForUpdate(email, VerificationPurpose.SIGNUP)
                .filter(v -> v.isVerifiedWithin(now, properties.verifiedTtl()))
                .orElseThrow(() -> new BusinessException(ErrorCode.EMAIL_NOT_VERIFIED));
        repository.delete(verification);
    }

    /**
     * 확인을 마친 코드를 한 번 더 받아 확인하고 기록을 지운다. 인증 완료 상태만으로는(이메일만 알면) 통과하지 못하게 코드를 다시 받는다. 확인하지 않았거나
     * 확인 후 {@code verified-ttl}이 지났으면 {@link ErrorCode#VERIFICATION_CODE_EXPIRED}다.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = BusinessException.class)
    public void consumeVerified(VerificationPurpose purpose, String email, String code) {
        LocalDateTime now = LocalDateTime.now();
        EmailVerification verification = repository
                .findForUpdate(email, purpose)
                .filter(v -> v.isVerifiedWithin(now, properties.verifiedTtl()))
                .orElseThrow(() -> new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED));
        checkCode(verification, email, code);
        repository.delete(verification);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(EmailVerification verification) {
        repository.delete(verification);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAll(String email) {
        repository.deleteAllByEmail(email);
    }

    private void checkCode(EmailVerification verification, String email, String code) {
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
    }

    private void sendMail(VerificationPurpose purpose, String to, String code) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            log.error("Verification email skipped: JavaMailSender is not configured (MAIL_HOST). purpose={}", purpose);
            throw new BusinessException(ErrorCode.EMAIL_SEND_FAILED);
        }
        String title = switch (purpose) {
            case SIGNUP -> "가입";
            case FIND_LOGIN_ID -> "아이디 찾기";
            case RESET_PASSWORD -> "비밀번호 재설정";
        };
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(to);
        message.setSubject(subject(purpose));
        message.setText("""
                AI 면접 %s 인증 코드입니다.

                인증 코드: %s

                %d분 안에 %s 화면에 입력해 주세요. 요청하지 않았다면 이 메일을 무시해 주세요.
                """.formatted(title, code, properties.codeTtl().toMinutes(), title));
        try {
            sender.send(message);
        } catch (MailException e) {
            log.error("Verification email failed. purpose={}", purpose, e);
            throw new BusinessException(ErrorCode.EMAIL_SEND_FAILED);
        }
    }

    /** 메일 제목. E2E가 Mailpit에서 이 제목으로 메일을 찾는다. */
    static String subject(VerificationPurpose purpose) {
        return switch (purpose) {
            case SIGNUP -> "[AI 면접] 가입 인증 코드";
            case FIND_LOGIN_ID -> "[AI 면접] 아이디 찾기 인증 코드";
            case RESET_PASSWORD -> "[AI 면접] 비밀번호 재설정 인증 코드";
        };
    }

    /** 6자리 코드는 경우의 수가 적어 이메일과 묶어 해시한다. 행이 용도별이므로 용도는 섞지 않아도 된다. */
    private static String hash(String email, String code) {
        return SecureTokens.hash(email + ":" + code);
    }
}
