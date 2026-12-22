package com.aiinterview.aiinterviewbackend.auth.application;

import com.aiinterview.aiinterviewbackend.user.domain.User;

/**
 * 소셜 로그인 결과. 바로 로그인하면 {@code user}, 기존 계정 비밀번호 확인이 필요하면 {@code linkToken}만 값이 있다.
 */
public record OAuth2LoginResult(User user, String linkToken) {

    static OAuth2LoginResult loggedIn(User user) {
        return new OAuth2LoginResult(user, null);
    }

    static OAuth2LoginResult pendingLink(String linkToken) {
        return new OAuth2LoginResult(null, linkToken);
    }
}
