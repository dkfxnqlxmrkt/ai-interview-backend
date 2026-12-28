package com.aiinterview.aiinterviewbackend.auth.jwt;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * RS256 비대칭키 기반 Access Token 인코더/디코더 (설계 문서 3-2의 1-1).
 *
 * <p>키 형식은 {@link JwtProperties}가 아니라 여기서 검사한다. 설정 바인딩 오류는 값(개인키)을 로그에 출력할 수 있다. 같은 이유로 오류에 원인 예외를 붙이지 않는다.
 */
@Configuration
public class JwtConfig {

    private static final int MIN_KEY_BITS = 2048;

    /** 서명 키(개인키 포함). {@code kid}는 공개키의 JWK Thumbprint(RFC 7638)다. */
    @Bean
    RSAKey jwtSigningKey(JwtProperties properties) {
        String name = "JWT_PRIVATE_KEY";
        if (properties.privateKey() == null || properties.privateKey().isBlank()) {
            throw new IllegalStateException(name + "가 비어 있습니다. RSA 개인키(PKCS#8 DER의 Base64 한 줄)를 넣어야 합니다.");
        }
        byte[] der = decodeBase64(name, properties.privateKey());
        try {
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            if (!(keyFactory.generatePrivate(new PKCS8EncodedKeySpec(der)) instanceof RSAPrivateCrtKey privateKey)) {
                throw new InvalidKeySpecException();
            }
            RSAPublicKey publicKey = (RSAPublicKey) keyFactory.generatePublic(
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            return jwk(name, publicKey).privateKey(privateKey).build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(name + "가 RSA PKCS#8 DER 형식이 아닙니다. PKCS#1이면"
                    + " `openssl pkcs8 -topk8 -nocrypt -outform DER`로 바꿔야 합니다."
                    + " (OpenSSL 3.0의 `genpkey -outform DER`는 PKCS#1을 냅니다)");
        }
    }

    /** 검증에 쓰고 JWKS로 내보내는 공개키: 현재 키 + 추가 공개키. 키 교체 중에는 현재 키가 추가 목록에도 있을 수 있어 중복을 뺀다. */
    @Bean
    JWKSet jwtPublicKeys(RSAKey jwtSigningKey, JwtProperties properties) {
        List<JWK> keys = Stream.<JWK>concat(
                        Stream.of(jwtSigningKey.toPublicJWK()),
                        properties.additionalPublicKeys().stream().map(JwtConfig::additionalPublicKey))
                .distinct()
                .toList();
        return new JWKSet(keys);
    }

    @Bean
    JwtEncoder jwtEncoder(RSAKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwtSigningKey)));
    }

    @Bean
    JwtDecoder jwtDecoder(JWKSet jwtPublicKeys, JwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(new ImmutableJWKSet<>(jwtPublicKeys))
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        // 만료(exp)·발급자(iss) 검증
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(properties.issuer()));
        return decoder;
    }

    private static RSAKey additionalPublicKey(String base64) {
        String name = "JWT_ADDITIONAL_PUBLIC_KEYS";
        byte[] der = decodeBase64(name, base64);
        try {
            return jwk(name, (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der)))
                    .build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(name + "에 RSA X.509 SubjectPublicKeyInfo DER 형식이 아닌 값이 있습니다.");
        }
    }

    private static byte[] decodeBase64(String name, String value) {
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + "가 올바른 Base64가 아닙니다. 줄바꿈·공백 없이 한 줄이어야 합니다.");
        }
    }

    private static RSAKey.Builder jwk(String name, RSAPublicKey publicKey) {
        int bits = publicKey.getModulus().bitLength();
        if (bits < MIN_KEY_BITS) {
            throw new IllegalStateException(name + "는 RSA " + MIN_KEY_BITS + "비트 이상이어야 합니다. (현재 " + bits + "비트)");
        }
        try {
            return new RSAKey.Builder(publicKey)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .keyIDFromThumbprint();
        } catch (JOSEException e) {
            throw new IllegalStateException("JWK Thumbprint를 계산하지 못했습니다.", e);
        }
    }
}
