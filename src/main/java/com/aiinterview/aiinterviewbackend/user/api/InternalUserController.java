package com.aiinterview.aiinterviewbackend.user.api;

import com.aiinterview.aiinterviewbackend.user.application.UserContact;
import com.aiinterview.aiinterviewbackend.user.application.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 클러스터 안의 다른 서비스만 부르는 계정 API (설계 문서 3-2의 4장). 인증이 없으므로 Ingress에 {@code /internal}을 열지 않는다. */
@RestController
@RequestMapping("/internal/v1/users")
@RequiredArgsConstructor
public class InternalUserController {

    private final UserService userService;

    @GetMapping("/{userId}/contact")
    public UserContact getContact(@PathVariable Long userId) {
        return userService.getContact(userId);
    }
}
