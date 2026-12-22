package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2LinkRequest;
import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2LinkRequestRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredential;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredentialRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnection;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnectionRepository;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기존 일반 계정의 비밀번호를 확인한 뒤 소셜 계정을 연결한다 (설계 문서 3-2의 1-7).
 *
 * <p>연결 대기 토큰은 {@link OAuth2LoginService}가 만든다(이 서비스는 PasswordEncoder를 거쳐 보안 설정에 의존하므로, 로그인 성공 핸들러 쪽에서
 * 의존하면 순환 참조가 된다). 연결하면 토큰을 삭제한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuth2LinkService {

    private final OAuth2LinkRequestRepository linkRequestRepository;
    private final UserCredentialRepository credentialRepository;
    private final UserOAuthConnectionRepository connectionRepository;
    private final AuthService authService;
    private final TokenService tokenService;

    /**
     * 비밀번호가 맞으면 연결하고 로그인 토큰을 발급한다. 틀리면 토큰은 유효 시간 동안 남고, 실패는 일반 로그인 실패 횟수로 센다.
     *
     * <p>실패 횟수·토큰 삭제는 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse confirm(String linkToken, String rawPassword, boolean rememberMe) {
        OAuth2LinkRequest request = linkRequestRepository
                .findByTokenHashForUpdate(SecureTokens.hash(linkToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_OAUTH2_LINK_TOKEN));
        if (request.isExpired(LocalDateTime.now())) {
            linkRequestRepository.delete(request);
            throw new BusinessException(ErrorCode.INVALID_OAUTH2_LINK_TOKEN);
        }
        User user = request.getUser();
        UserCredential credential = credentialRepository
                .findByUserIdForUpdate(user.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_CREDENTIALS));
        authService.verifyPassword(credential, rawPassword);

        linkRequestRepository.delete(request);
        // 확인을 기다리는 동안 다른 소셜 계정이 연결됐거나 이 소셜 계정이 다른 사용자에 연결됐으면 덮어쓰지 않는다.
        if (connectionRepository.existsByUserIdAndProvider(user.getId(), request.getProvider())
                || connectionRepository
                        .findByProviderAndOauth2UserId(request.getProvider(), request.getOauth2UserId())
                        .isPresent()) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }
        connectionRepository.save(new UserOAuthConnection(user, request.getProvider(), request.getOauth2UserId()));
        log.info(
                "OAuth2 account connected after password check. userId={}, provider={}",
                user.getId(),
                request.getProvider().getName());
        return tokenService.issue(user, rememberMe);
    }
}
