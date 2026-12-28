package com.aiinterview.aiinterviewbackend.user.application;

import com.aiinterview.aiinterviewbackend.auth.domain.UserCredentialRepository;
import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnectionRepository;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final UserOAuthConnectionRepository connectionRepository;
    private final UserCredentialRepository credentialRepository;

    @Transactional(readOnly = true)
    public UserProfile getProfile(Long userId) {
        return toProfile(getUser(userId));
    }

    @Transactional(readOnly = true)
    public UserContact getContact(Long userId) {
        User user = getUser(userId);
        return new UserContact(user.getEmail(), user.getName());
    }

    /** 각 항목은 null이면 유지, Optional.empty()면 삭제, 값이 있으면 변경한다. (JSON Merge Patch) */
    @Transactional
    public UserProfile updateProfile(
            Long userId,
            Optional<String> name,
            Optional<String> phoneNumber,
            Optional<LocalDate> birthDate,
            Optional<String> gender) {
        User user = getUser(userId);
        if (phoneNumber != null
                && phoneNumber.isPresent()
                && userRepository.existsByPhoneNumberAndIdNot(phoneNumber.get(), userId)) {
            throw new BusinessException(ErrorCode.DUPLICATE_PHONE_NUMBER);
        }
        user.updateProfile(name, phoneNumber, birthDate, gender);
        return toProfile(user);
    }

    private User getUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    private UserProfile toProfile(User user) {
        return new UserProfile(
                user,
                credentialRepository.existsByUserId(user.getId()),
                connectionRepository.findAllWithProviderByUserId(user.getId()).stream()
                        .map(UserProfile.OAuthConnection::from)
                        .toList());
    }
}
