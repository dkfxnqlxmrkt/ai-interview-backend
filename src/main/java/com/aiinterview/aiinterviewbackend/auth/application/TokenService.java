package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.RefreshToken;
import com.aiinterview.aiinterviewbackend.auth.domain.RefreshTokenRepository;
import com.aiinterview.aiinterviewbackend.auth.jwt.AccessTokenIssuer;
import com.aiinterview.aiinterviewbackend.auth.jwt.JwtProperties;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Access/Refresh Token 발급, 재발급(교체), 폐기. */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenService {

    private final AccessTokenIssuer accessTokenIssuer;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtProperties properties;

    @Transactional
    public TokenResponse issue(User user) {
        String refreshToken = SecureTokens.generate();
        LocalDateTime expiresAt = LocalDateTime.now().plus(properties.refreshTokenTtl());
        refreshTokenRepository.save(new RefreshToken(user, SecureTokens.hash(refreshToken), expiresAt));
        return TokenResponse.bearer(
                accessTokenIssuer.issue(user),
                refreshToken,
                properties.accessTokenTtl().toSeconds());
    }

    /**
     * Refresh Token을 교체(rotation)하고 새 토큰 쌍을 발급한다.
     *
     * <p>이미 폐기된 토큰이 다시 사용되면 탈취로 보고 해당 사용자의 모든 Refresh Token을 폐기한다.
     * 이 폐기는 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse refresh(String rawRefreshToken) {
        LocalDateTime now = LocalDateTime.now();
        RefreshToken token = refreshTokenRepository
                .findByTokenHashForUpdate(SecureTokens.hash(rawRefreshToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));

        if (token.isRevoked()) {
            Long userId = token.getUser().getId();
            int revoked = refreshTokenRepository.revokeAllByUserId(userId, now);
            log.warn("Revoked refresh token reused. userId={}, revokedTokens={}", userId, revoked);
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
        if (token.isExpired(now)) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }

        token.revoke(now);
        return issue(token.getUser());
    }

    /** 로그아웃. 존재하지 않거나 이미 폐기된 토큰이어도 성공으로 처리한다. */
    @Transactional
    public void revoke(String rawRefreshToken) {
        refreshTokenRepository
                .findByTokenHashForUpdate(SecureTokens.hash(rawRefreshToken))
                .ifPresent(token -> token.revoke(LocalDateTime.now()));
    }
}
