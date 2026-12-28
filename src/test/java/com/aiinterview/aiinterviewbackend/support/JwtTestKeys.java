package com.aiinterview.aiinterviewbackend.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.util.Base64;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** JWT 서명 키. 개인키를 커밋하지 않도록 테스트 JVM마다 새로 만들고, 모든 Spring 컨텍스트가 같은 키를 쓴다. */
@TestConfiguration(proxyBeanMethods = false)
public class JwtTestKeys {

    /** 서버가 서명에 쓰는 키 */
    public static final RSAKey CURRENT = generate(2048);

    /** 추가 공개키로 등록한 이전 키 */
    public static final RSAKey PREVIOUS = generate(2048);

    @Bean
    DynamicPropertyRegistrar jwtKeyProperties() {
        return registry -> {
            registry.add("app.auth.jwt.private-key", () -> privateKey(CURRENT));
            registry.add("app.auth.jwt.additional-public-keys", () -> publicKey(PREVIOUS));
        };
    }

    public static RSAKey generate(int bits) {
        try {
            return new RSAKeyGenerator(bits, true).keyIDFromThumbprint(true).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code JWT_PRIVATE_KEY} 형식 (PKCS#8 DER의 Base64) */
    public static String privateKey(RSAKey key) {
        try {
            return Base64.getEncoder().encodeToString(key.toRSAPrivateKey().getEncoded());
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code JWT_ADDITIONAL_PUBLIC_KEYS} 형식 (X.509 SubjectPublicKeyInfo DER의 Base64) */
    public static String publicKey(RSAKey key) {
        try {
            return Base64.getEncoder().encodeToString(key.toRSAPublicKey().getEncoded());
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
