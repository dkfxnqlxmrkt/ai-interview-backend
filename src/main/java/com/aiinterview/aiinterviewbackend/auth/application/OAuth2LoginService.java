package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2Provider;
import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2ProviderRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnection;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnectionRepository;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 소셜 로그인 사용자를 서비스 사용자로 연결한다.
 *
 * <ol>
 *   <li>이미 연결된 소셜 계정이면 해당 사용자로 로그인
 *   <li>같은 이메일의 사용자가 있으면, 제공자가 이메일을 인증한 경우에만 그 사용자에 연결
 *   <li>없으면 새 사용자를 만들고 연결
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuth2LoginService {

    private final OAuth2ProviderRepository providerRepository;
    private final UserOAuthConnectionRepository connectionRepository;
    private final UserRepository userRepository;

    @Transactional
    public User loginOrRegister(OAuth2UserInfo info) {
        OAuth2Provider provider = providerRepository
                .findByNameAndActivationTrue(info.provider())
                .orElseThrow(() -> new BusinessException(ErrorCode.UNSUPPORTED_OAUTH2_PROVIDER));
        if (!StringUtils.hasText(info.providerUserId()) || !StringUtils.hasText(info.email())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        return connectionRepository
                .findByProviderAndOauth2UserId(provider, info.providerUserId())
                .map(UserOAuthConnection::getUser)
                .orElseGet(() -> connect(provider, info));
    }

    private User connect(OAuth2Provider provider, OAuth2UserInfo info) {
        User user = userRepository
                .findByEmail(info.email())
                .map(existing -> linkExisting(existing, provider, info))
                .orElseGet(() -> userRepository.save(User.create(displayName(info), info.email())));
        connectionRepository.save(new UserOAuthConnection(user, provider, info.providerUserId()));
        log.info("OAuth2 account connected. userId={}, provider={}", user.getId(), provider.getName());
        return user;
    }

    private User linkExisting(User existing, OAuth2Provider provider, OAuth2UserInfo info) {
        // 이메일 인증이 안 된 소셜 계정으로 기존 계정을 가져가는 것을 막는다.
        if (!info.emailVerified()) {
            throw new BusinessException(ErrorCode.OAUTH2_EMAIL_NOT_VERIFIED);
        }
        // 같은 제공자의 다른 소셜 계정이 이미 연결되어 있으면 덮어쓰지 않는다.
        if (connectionRepository.existsByUserIdAndProvider(existing.getId(), provider)) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }
        return existing;
    }

    private String displayName(OAuth2UserInfo info) {
        if (StringUtils.hasText(info.name())) {
            return info.name();
        }
        return info.email().substring(0, info.email().indexOf('@'));
    }
}
