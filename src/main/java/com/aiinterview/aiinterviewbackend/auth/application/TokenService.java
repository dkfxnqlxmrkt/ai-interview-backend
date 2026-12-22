package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.RefreshToken;
import com.aiinterview.aiinterviewbackend.auth.domain.RefreshTokenRepository;
import com.aiinterview.aiinterviewbackend.auth.jwt.AccessTokenIssuer;
import com.aiinterview.aiinterviewbackend.auth.jwt.JwtProperties;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import java.time.Duration;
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

    /** 로그인(일반·Google 코드 교환·Google 연결 확인) 때 토큰을 발급한다. 최대 기한은 지금부터 센다. */
    @Transactional
    public TokenResponse issue(User user, boolean rememberMe) {
        LocalDateTime maxExpiresAt = LocalDateTime.now()
                .plus(properties.refreshToken().of(rememberMe).maxTtl());
        return response(create(user, rememberMe, maxExpiresAt));
    }

    /** 새 Refresh Token 행을 저장한다. 미사용 만료는 최대 기한을 넘지 않는다. */
    private Issued create(User user, boolean rememberMe, LocalDateTime maxExpiresAt) {
        String refreshToken = SecureTokens.generate();
        LocalDateTime idleExpiresAt = LocalDateTime.now()
                .plus(properties.refreshToken().of(rememberMe).idleTtl());
        LocalDateTime expiresAt = idleExpiresAt.isBefore(maxExpiresAt) ? idleExpiresAt : maxExpiresAt;
        RefreshToken saved = refreshTokenRepository.save(
                new RefreshToken(user, SecureTokens.hash(refreshToken), rememberMe, expiresAt, maxExpiresAt));
        return new Issued(refreshToken, saved);
    }

    /** 유지를 고르면 쿠키가 최대 기한까지 남고, 아니면 세션 쿠키다. */
    private TokenResponse response(Issued issued) {
        RefreshToken token = issued.token();
        Duration maxAge = token.isRememberMe() ? Duration.between(LocalDateTime.now(), token.getMaxExpiresAt()) : null;
        return TokenResponse.bearer(
                accessTokenIssuer.issue(token.getUser()),
                properties.accessTokenTtl().toSeconds(),
                issued.raw(),
                maxAge);
    }

    private record Issued(String raw, RefreshToken token) {}

    /**
     * Refresh Token을 교체(rotation)하고 새 토큰 쌍을 발급한다. 새 토큰은 유지 여부와 최대 기한을 이어받는다.
     *
     * <p>이미 폐기된 토큰이 다시 사용되면 탈취로 보고 해당 사용자의 모든 Refresh Token을 폐기한다.
     * 이 폐기는 예외를 던지더라도 커밋되어야 하므로 {@link BusinessException}에서는 롤백하지 않는다.
     * 예외: 재발급으로 교체된 직전 토큰이 재사용 유예 안에 다시 오면 새 토큰을 한 번 더 발급한다(동시 요청 겹침).
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse refresh(String rawRefreshToken) {
        if (rawRefreshToken == null) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
        LocalDateTime now = LocalDateTime.now();
        RefreshToken token = refreshTokenRepository
                .findByTokenHashForUpdate(SecureTokens.hash(rawRefreshToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));

        boolean inGrace = token.isRevoked()
                && token.isInReuseGrace(now, properties.refreshToken().reuseGrace());
        if (token.isRevoked() && !inGrace) {
            Long userId = token.getUser().getId();
            int revoked = refreshTokenRepository.revokeAllByUserId(userId, now);
            log.warn("Revoked refresh token reused. userId={}, revokedTokens={}", userId, revoked);
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
        if (token.isExpired(now)) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }

        Issued next = create(token.getUser(), token.isRememberMe(), token.getMaxExpiresAt());
        if (inGrace) {
            log.info(
                    "Rotated refresh token reused within grace. userId={}",
                    token.getUser().getId());
        } else {
            token.replaceWith(next.token(), now);
        }
        return response(next);
    }

    /** 로그아웃. 쿠키가 없거나 존재하지 않거나 이미 폐기된 토큰이어도 성공으로 처리한다. */
    @Transactional
    public void revoke(String rawRefreshToken) {
        if (rawRefreshToken == null) {
            return;
        }
        refreshTokenRepository
                .findByTokenHashForUpdate(SecureTokens.hash(rawRefreshToken))
                .ifPresent(token -> token.revoke(LocalDateTime.now()));
    }

    /** 미사용 만료가 지난 Refresh Token을 지운다. 여러 인스턴스에서 겹쳐 실행돼도 DELETE라 무해하다. */
    @Transactional
    public int deleteExpired(LocalDateTime now) {
        int deleted = refreshTokenRepository.deleteExpired(now);
        log.info("Expired refresh tokens deleted. count={}", deleted);
        return deleted;
    }
}
