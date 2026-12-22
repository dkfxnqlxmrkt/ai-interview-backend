package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2AuthorizationCode;
import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2AuthorizationCodeRepository;
import com.aiinterview.aiinterviewbackend.auth.oauth2.OAuth2Properties;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * OAuth2 로그인 결과를 프론트엔드에 넘기기 위한 일회용 코드.
 *
 * <p>리다이렉트 URL에는 JWT 대신 짧게 유효한 코드만 담고, 프론트엔드가 이 코드를 POST로 토큰과 교환한다.
 */
@Service
@RequiredArgsConstructor
public class OAuth2AuthorizationCodeService {

    private final OAuth2AuthorizationCodeRepository codeRepository;
    private final OAuth2Properties properties;
    private final TokenService tokenService;

    @Transactional
    public String create(User user) {
        LocalDateTime now = LocalDateTime.now();
        codeRepository.deleteExpired(now);
        String code = SecureTokens.generate();
        codeRepository.save(new OAuth2AuthorizationCode(
                user, SecureTokens.hash(code), now.plus(properties.authorizationCodeTtl())));
        return code;
    }

    /** 코드는 한 번만 사용할 수 있으며, 교환에 성공하거나 만료되면 삭제된다. */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse exchange(String code, boolean rememberMe) {
        OAuth2AuthorizationCode authorizationCode = codeRepository
                .findByCodeHashForUpdate(SecureTokens.hash(code))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_AUTHORIZATION_CODE));
        codeRepository.delete(authorizationCode);
        if (authorizationCode.isExpired(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.INVALID_AUTHORIZATION_CODE);
        }
        return tokenService.issue(authorizationCode.getUser(), rememberMe);
    }
}
