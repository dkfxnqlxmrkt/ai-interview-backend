package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.EmailVerification;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredential;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredentialRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnectionRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.VerificationPurpose;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 아이디 찾기·비밀번호 재설정 (설계 문서 3-2의 1-8).
 *
 * <p>가입 여부·아이디와 이메일의 일치 여부가 응답으로 드러나지 않게 한다. 코드 요청은 어느 경우든 같은 방식으로 코드 기록을 만들고(재발송 간격도 같음) 메일만
 * 보내지 않는다. 그러면 메일을 받지 못한 요청의 코드 확인은 틀린 코드와 같은 오류가 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountRecoveryService {

    private final EmailVerificationService verificationService;
    private final UserRepository userRepository;
    private final UserCredentialRepository credentialRepository;
    private final UserOAuthConnectionRepository connectionRepository;
    private final AuthService authService;

    /**
     * @param loginId 일반 로그인 아이디. Google로만 가입한 계정이면 null
     * @param oauthProviders 연결된 소셜 로그인 제공자 이름(예: GOOGLE), 연동일 오름차순
     */
    public record LoginIdResult(String loginId, List<String> oauthProviders) {}

    @Transactional
    public void requestLoginId(String email) {
        String code = verificationService.issue(VerificationPurpose.FIND_LOGIN_ID, email);
        if (userRepository.existsByEmail(email)) {
            verificationService.sendAfterCommit(VerificationPurpose.FIND_LOGIN_ID, email, code);
        }
    }

    /** 코드를 확인하고 그 이메일 계정의 아이디를 돌려준다. 코드는 한 번만 쓴다. */
    @Transactional(noRollbackFor = BusinessException.class)
    public LoginIdResult confirmLoginId(String email, String code) {
        EmailVerification verification = verificationService.confirm(VerificationPurpose.FIND_LOGIN_ID, email, code);
        // 코드를 받은 뒤 탈퇴한 경우. 메일을 받지 못한 경우와 같은 오류로 둔다.
        User user = userRepository
                .findByEmail(email)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_VERIFICATION_CODE));
        verificationService.delete(verification);
        return new LoginIdResult(
                credentialRepository
                        .findByUserId(user.getId())
                        .map(UserCredential::getLoginId)
                        .orElse(null),
                connectionRepository.findAllWithProviderByUserId(user.getId()).stream()
                        .map(connection -> connection.getProvider().getName())
                        .toList());
    }

    @Transactional
    public void requestPasswordReset(String loginId, String email) {
        String code = verificationService.issue(VerificationPurpose.RESET_PASSWORD, email);
        boolean matches = credentialRepository
                .findByLoginId(loginId)
                .filter(credential -> credential.getUser().getEmail().equals(email))
                .isPresent();
        if (matches) {
            verificationService.sendAfterCommit(VerificationPurpose.RESET_PASSWORD, email, code);
        }
    }

    /** 화면이 새 비밀번호를 받기 전에 코드가 맞는지 확인한다. */
    @Transactional(noRollbackFor = BusinessException.class)
    public void confirmPasswordReset(String email, String code) {
        verificationService.confirm(VerificationPurpose.RESET_PASSWORD, email, code);
    }

    /**
     * 확인을 마친 코드로 새 비밀번호를 정한다. Refresh Token을 모두 폐기하고, 메일 소유를 확인했으므로 로그인 잠금도 푼다.
     *
     * <p>실패 횟수는 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public void completePasswordReset(String email, String code, String newPassword) {
        verificationService.consumeVerified(VerificationPurpose.RESET_PASSWORD, email, code);
        // 요청 때 아이디·이메일이 일치한 계정만 맞는 코드를 받는다. 그 뒤 계정이 바뀐 경우만 여기에 걸린다.
        UserCredential credential = userRepository
                .findByEmail(email)
                .flatMap(user -> credentialRepository.findByUserIdForUpdate(user.getId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_VERIFICATION_CODE));
        credential.unlock();
        authService.setPassword(credential, newPassword);
    }
}
