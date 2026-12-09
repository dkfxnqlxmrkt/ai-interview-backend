package com.aiinterview.aiinterviewbackend.notification.api;

import com.aiinterview.aiinterviewbackend.notification.application.SseEmitterRegistry;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 리포트 완료·실패 알림 SSE 구독 (설계 문서 3-2의 2-3). */
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final SseEmitterRegistry registry;

    /**
     * {@code Authorization} 헤더로 인증한다(토큰을 쿼리로 받지 않는다). 연결 직후 {@code CONNECTED}를 보내고, 이후 {@code REPORT_READY}
     * / {@code REPORT_FAILED}를 보낸다. 연결 중 토큰이 만료돼도 연결은 유지된다.
     */
    @GetMapping(value = "/subscribe", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribe(@AuthenticationPrincipal Jwt jwt, HttpServletResponse response) {
        // Nginx 등 프록시가 응답을 모아 두지 않고 바로 흘려보내도록 한다.
        response.setHeader("X-Accel-Buffering", "no");
        return registry.connect(Long.valueOf(jwt.getSubject()));
    }
}
