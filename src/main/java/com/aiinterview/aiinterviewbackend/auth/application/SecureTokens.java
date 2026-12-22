package com.aiinterview.aiinterviewbackend.auth.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Refresh Token·일회용 코드 같은 불투명(opaque) 토큰 생성과 저장용 해시. */
final class SecureTokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 32;

    private SecureTokens() {}

    /** URL에 그대로 쓸 수 있는 256비트 난수 문자열 */
    static String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 숫자 6자리 일회용 코드 (000000~999999) */
    static String sixDigitCode() {
        return "%06d".formatted(RANDOM.nextInt(1_000_000));
    }

    /** DB에는 원문 대신 SHA-256 해시(hex 64자)를 저장한다. */
    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
