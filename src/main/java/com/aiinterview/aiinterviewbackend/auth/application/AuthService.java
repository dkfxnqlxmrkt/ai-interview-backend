package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.UserCredential;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredentialRepository;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 일반(아이디/비밀번호) 회원가입·로그인. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final UserCredentialRepository credentialRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final LoginLockProperties loginLockProperties;
    private final EmailVerificationService emailVerificationService;

    /** 존재하지 않는 아이디로 로그인할 때도 비밀번호 비교 시간을 맞추기 위한 더미 해시 */
    private String dummyPasswordHash;

    /** 이메일 인증({@link EmailVerificationService})을 마친 이메일만 가입한다. 인증 기록은 가입과 함께 지운다. */
    @Transactional
    public Long signup(String loginId, String rawPassword, String name, String email) {
        if (credentialRepository.existsByLoginId(loginId)) {
            throw new BusinessException(ErrorCode.DUPLICATE_LOGIN_ID);
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }
        emailVerificationService.consumeVerified(email);
        User user = userRepository.save(User.create(name, email));
        credentialRepository.save(new UserCredential(user, loginId, passwordEncoder.encode(rawPassword)));
        return user.getId();
    }

    /**
     * 일반 로그인. 연속 실패가 {@link LoginLockProperties#maxFailedAttempts()}에 도달하면 계정을 잠그고,
     * 잠긴 동안은 비밀번호를 확인하지 않고 {@link ErrorCode#ACCOUNT_LOCKED}로 응답한다.
     *
     * <p>실패 횟수·잠금은 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse login(String loginId, String rawPassword) {
        UserCredential credential =
                credentialRepository.findByLoginIdForUpdate(loginId).orElse(null);
        if (credential == null) {
            passwordEncoder.matches(rawPassword, dummyPasswordHash());
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        verifyPassword(credential, rawPassword);
        return tokenService.issue(credential.getUser());
    }

    /**
     * 비밀번호를 확인하고 잠금·실패 횟수를 갱신한다. 일반 로그인과 Google 계정 연결 확인({@link OAuth2LinkService})이 같은 실패 횟수를 쓴다.
     *
     * <p>호출자 트랜잭션은 {@link BusinessException}에서 롤백하지 않아야 실패 횟수가 남는다.
     */
    public void verifyPassword(UserCredential credential, String rawPassword) {
        LocalDateTime now = LocalDateTime.now();
        Long userId = credential.getUser().getId();
        if (credential.releaseExpiredLock(now, loginLockProperties.duration())) {
            log.info("Login lock expired and released. userId={}", userId);
        }
        if (credential.isLocked(now, loginLockProperties.duration())) {
            throw new BusinessException(ErrorCode.ACCOUNT_LOCKED);
        }
        if (!passwordEncoder.matches(rawPassword, credential.getPassword())) {
            if (credential.recordLoginFailure(now, loginLockProperties.maxFailedAttempts())) {
                log.warn(
                        "Account locked after consecutive login failures. userId={}, failedLoginCount={}",
                        userId,
                        credential.getFailedLoginCount());
                throw new BusinessException(ErrorCode.ACCOUNT_LOCKED);
            }
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        credential.recordLoginSuccess();
    }

    private String dummyPasswordHash() {
        if (dummyPasswordHash == null) {
            dummyPasswordHash = passwordEncoder.encode("dummy-password-for-timing");
        }
        return dummyPasswordHash;
    }
}
