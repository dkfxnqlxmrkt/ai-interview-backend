package com.aiinterview.aiinterviewbackend.user.application;

/** 알림을 받을 회원의 연락처 (설계 문서 3-2의 4-1). 개인정보이므로 로그에 남기지 않는다. */
public record UserContact(String email, String name) {}
