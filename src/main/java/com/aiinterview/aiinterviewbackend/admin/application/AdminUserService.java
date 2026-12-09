package com.aiinterview.aiinterviewbackend.admin.application;

import com.aiinterview.aiinterviewbackend.auth.application.LoginLockProperties;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredential;
import com.aiinterview.aiinterviewbackend.auth.domain.UserCredentialRepository;
import com.aiinterview.aiinterviewbackend.global.api.PageResponse;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관리자 사용자 관리: 목록 조회, 로그인 잠금 해제. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

    /** 가입일 내림차순. 같은 시각이면 idx 내림차순으로 순서를 고정한다. */
    private static final Sort USER_ORDER = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final UserRepository userRepository;
    private final UserCredentialRepository credentialRepository;
    private final LoginLockProperties loginLockProperties;

    @Transactional(readOnly = true)
    public PageResponse<AdminUserResponse> getUsers(int page, int size) {
        Page<User> users = userRepository.findAll(PageRequest.of(page, size, USER_ORDER));
        Map<Long, UserCredential> credentials =
                credentialRepository.findAllByUserIds(users.map(User::getId).toList()).stream()
                        .collect(Collectors.toMap(c -> c.getUser().getId(), Function.identity(), (a, b) -> a));
        LocalDateTime now = LocalDateTime.now();
        return PageResponse.of(
                users,
                user -> AdminUserResponse.of(user, credentials.get(user.getId()), now, loginLockProperties.duration()));
    }

    /** 로그인 잠금을 해제하고 실패 횟수를 초기화한다. 잠기지 않은 사용자도 성공으로 처리한다. */
    @Transactional
    public AdminUserResponse unlock(Long userId, Long adminUserId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        UserCredential credential =
                credentialRepository.findByUserIdForUpdate(userId).orElse(null);
        if (credential != null) {
            credential.unlock();
        }
        log.info("Login lock released by admin. userId={}, adminUserId={}", userId, adminUserId);
        return AdminUserResponse.of(user, credential, LocalDateTime.now(), loginLockProperties.duration());
    }
}
