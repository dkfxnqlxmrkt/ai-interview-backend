package com.aiinterview.aiinterviewbackend.auth.domain;

/** 이메일 인증 코드의 용도. 용도마다 코드를 따로 저장해 다른 용도의 코드로는 확인할 수 없다. (설계 문서 3-2의 1-6, 1-8) */
public enum VerificationPurpose {
    SIGNUP,
    FIND_LOGIN_ID,
    RESET_PASSWORD
}
