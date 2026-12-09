package com.aiinterview.aiinterviewbackend.admin.api;

import com.aiinterview.aiinterviewbackend.admin.application.AdminUserResponse;
import com.aiinterview.aiinterviewbackend.admin.application.AdminUserService;
import com.aiinterview.aiinterviewbackend.global.api.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 관리자 사용자 관리 API. {@code /api/v1/admin/**}는 SecurityConfig에서 {@code ROLE_ADMIN}만 허용한다. */
@RestController
@RequestMapping("/api/v1/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private static final int MAX_PAGE_SIZE = 100;

    private final AdminUserService adminUserService;

    /** 전체 사용자 목록. 가입일 내림차순. */
    @GetMapping
    public PageResponse<AdminUserResponse> getUsers(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return adminUserService.getUsers(page, size);
    }

    @PatchMapping("/{userId}/unlock")
    public AdminUserResponse unlock(@PathVariable Long userId, @AuthenticationPrincipal Jwt jwt) {
        return adminUserService.unlock(userId, Long.valueOf(jwt.getSubject()));
    }
}
