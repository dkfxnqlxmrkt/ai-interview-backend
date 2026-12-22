package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2LinkRequest;
import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2LinkRequestRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2Provider;
import com.aiinterview.aiinterviewbackend.auth.domain.OAuth2ProviderRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnection;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnectionRepository;
import com.aiinterview.aiinterviewbackend.auth.oauth2.OAuth2Properties;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.time.LocalDateTime;
import java.util.Locale;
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
 *   <li>같은 이메일의 사용자가 있으면, 제공자가 이메일을 인증한 경우에만 그 사용자에 연결한다. Gmail·회사용(hd) 계정은 바로 연결하고, 그
 *       밖의 이메일은 기존 계정 비밀번호를 확인한 뒤 연결한다({@link OAuth2LinkService}).
 *   <li>없으면 제공자가 이메일을 인증한 경우에만 새 사용자를 만들고 연결
 * </ol>
 *
 * <p>규칙은 설계 문서 3-2의 1-7.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuth2LoginService {

    private final OAuth2ProviderRepository providerRepository;
    private final UserOAuthConnectionRepository connectionRepository;
    private final UserRepository userRepository;
    private final OAuth2LinkRequestRepository linkRequestRepository;
    private final OAuth2Properties properties;

    @Transactional
    public OAuth2LoginResult loginOrRegister(OAuth2UserInfo info) {
        OAuth2Provider provider = providerRepository
                .findByNameAndActivationTrue(info.provider())
                .orElseThrow(() -> new BusinessException(ErrorCode.UNSUPPORTED_OAUTH2_PROVIDER));
        if (!StringUtils.hasText(info.providerUserId()) || !StringUtils.hasText(info.email())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        return connectionRepository
                .findByProviderAndOauth2UserId(provider, info.providerUserId())
                .map(connection -> OAuth2LoginResult.loggedIn(connection.getUser()))
                .orElseGet(() -> connect(provider, info));
    }

    private OAuth2LoginResult connect(OAuth2Provider provider, OAuth2UserInfo info) {
        // 이메일 인증이 안 된 소셜 계정으로는 가입하지도, 기존 계정을 가져가지도 못하게 한다.
        if (!info.emailVerified()) {
            throw new BusinessException(ErrorCode.OAUTH2_EMAIL_NOT_VERIFIED);
        }
        User existing = userRepository.findByEmail(info.email()).orElse(null);
        if (existing == null) {
            return OAuth2LoginResult.loggedIn(
                    saveConnection(userRepository.save(User.create(displayName(info), info.email())), provider, info));
        }
        // 같은 제공자의 다른 소셜 계정이 이미 연결되어 있으면 덮어쓰지 않는다.
        if (connectionRepository.existsByUserIdAndProvider(existing.getId(), provider)) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }
        if (isProviderOwnedEmail(info)) {
            return OAuth2LoginResult.loggedIn(saveConnection(existing, provider, info));
        }
        log.info(
                "OAuth2 connection pending password check. userId={}, provider={}",
                existing.getId(),
                provider.getName());
        return OAuth2LoginResult.pendingLink(createLinkToken(existing, provider, info.providerUserId()));
    }

    /** 리다이렉트 URL로 나가는 연결 대기 토큰. 원문 대신 해시만 저장한다. */
    private String createLinkToken(User user, OAuth2Provider provider, String oauth2UserId) {
        LocalDateTime now = LocalDateTime.now();
        linkRequestRepository.deleteExpired(now);
        String token = SecureTokens.generate();
        linkRequestRepository.save(new OAuth2LinkRequest(
                user, provider, oauth2UserId, SecureTokens.hash(token), now.plus(properties.linkTokenTtl())));
        return token;
    }

    /** Gmail이나 회사용(hd) Google 계정은 Google이 그 이메일 주소의 주인을 관리하므로 바로 연결한다. */
    private static boolean isProviderOwnedEmail(OAuth2UserInfo info) {
        return info.email().toLowerCase(Locale.ROOT).endsWith("@gmail.com") || StringUtils.hasText(info.hostedDomain());
    }

    private User saveConnection(User user, OAuth2Provider provider, OAuth2UserInfo info) {
        connectionRepository.save(new UserOAuthConnection(user, provider, info.providerUserId()));
        log.info("OAuth2 account connected. userId={}, provider={}", user.getId(), provider.getName());
        return user;
    }

    private String displayName(OAuth2UserInfo info) {
        if (StringUtils.hasText(info.name())) {
            return info.name();
        }
        return info.email().substring(0, info.email().indexOf('@'));
    }
}
