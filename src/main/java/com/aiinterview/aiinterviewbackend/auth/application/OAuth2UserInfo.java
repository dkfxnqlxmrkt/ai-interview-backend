package com.aiinterview.aiinterviewbackend.auth.application;

/**
 * 소셜 로그인 제공자에서 받은 사용자 정보.
 *
 * @param provider 제공자 이름 ({@code oauth2_providers.name}, 예: GOOGLE)
 * @param providerUserId 제공자 측 사용자 식별자 (Google은 {@code sub})
 * @param emailVerified 제공자가 이메일 소유를 확인했는지 여부
 * @param hostedDomain Google Workspace(회사용) 계정의 도메인 ({@code hd} 클레임). 개인 계정이면 null
 */
public record OAuth2UserInfo(
        String provider,
        String providerUserId,
        String email,
        boolean emailVerified,
        String name,
        String hostedDomain) {}
