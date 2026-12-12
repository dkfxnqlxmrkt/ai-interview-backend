package com.aiinterview.aiinterviewbackend.user.application;

import com.aiinterview.aiinterviewbackend.auth.domain.UserOAuthConnectionRepository;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.user.domain.User;
import com.aiinterview.aiinterviewbackend.user.domain.UserRepository;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final UserOAuthConnectionRepository connectionRepository;

    @Transactional(readOnly = true)
    public UserProfile getProfile(Long userId) {
        return toProfile(getUser(userId));
    }

    @Transactional
    public UserProfile updateProfile(Long userId, String name, String phoneNumber, LocalDate birthDate, String gender) {
        User user = getUser(userId);
        if (phoneNumber != null && userRepository.existsByPhoneNumberAndIdNot(phoneNumber, userId)) {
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
                connectionRepository.findAllWithProviderByUserId(user.getId()).stream()
                        .map(UserProfile.OAuthConnection::from)
                        .toList());
    }
}
