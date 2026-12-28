package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.auth.jwt.JwtConfig;
import com.aiinterview.aiinterviewbackend.auth.jwt.JwtProperties;
import com.aiinterview.aiinterviewbackend.support.JwtTestKeys;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.stream.Stream;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** JWT 키 설정이 잘못되면 원인을 알 수 있는 오류로 기동에 실패하고, 오류에 키 값이 들어가지 않는지 확인한다. */
class JwtConfigTest {

    private static final String CURRENT = JwtTestKeys.privateKey(JwtTestKeys.CURRENT);

    @EnableConfigurationProperties(JwtProperties.class)
    static class Properties {}

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, JwtConfig.class)
            .withPropertyValues("app.auth.jwt.issuer=ai-interview");

    @Test
    void 개인키가_비어_있으면_기동에_실패한다() {
        assertFails("", "", "JWT_PRIVATE_KEY가 비어 있습니다");
    }

    @Test
    void 개인키가_Base64가_아니면_기동에_실패한다() {
        assertFails("-----BEGIN PRIVATE KEY-----", "", "JWT_PRIVATE_KEY가 올바른 Base64가 아닙니다");
    }

    @Test
    void 개인키가_PKCS1이면_바꾸는_방법을_알려_주며_기동에_실패한다() throws Exception {
        PrivateKey key = JwtTestKeys.CURRENT.toRSAPrivateKey();
        // 2048비트 RSA의 PKCS#8 DER은 앞 26바이트 헤더 뒤에 PKCS#1이 그대로 들어 있다
        byte[] pkcs1 = Arrays.copyOfRange(key.getEncoded(), 26, key.getEncoded().length);

        assertFails(Base64.getEncoder().encodeToString(pkcs1), "", "openssl pkcs8 -topk8");
    }

    @Test
    void 키가_2048비트보다_작으면_기동에_실패한다() {
        assertFails(JwtTestKeys.privateKey(JwtTestKeys.generate(1024)), "", "JWT_PRIVATE_KEY는 RSA 2048비트 이상");
        assertFails(
                CURRENT,
                JwtTestKeys.publicKey(JwtTestKeys.generate(1024)),
                "JWT_ADDITIONAL_PUBLIC_KEYS는 RSA 2048비트 이상");
    }

    @Test
    void 추가_공개키_자리에_개인키를_넣으면_기동에_실패한다() {
        assertFails(CURRENT, JwtTestKeys.privateKey(JwtTestKeys.PREVIOUS), "JWT_ADDITIONAL_PUBLIC_KEYS에 RSA X.509");
    }

    @Test
    void 추가_공개키는_쉼표로_여러_개를_받고_현재_키와_겹치면_한_번만_내보낸다() {
        String additional =
                JwtTestKeys.publicKey(JwtTestKeys.CURRENT) + ", " + JwtTestKeys.publicKey(JwtTestKeys.PREVIOUS);

        run(CURRENT, additional)
                .run(context -> assertThat(context.getBean(JWKSet.class).getKeys())
                        .extracting(JWK::getKeyID)
                        .containsExactly(JwtTestKeys.CURRENT.getKeyID(), JwtTestKeys.PREVIOUS.getKeyID()));
    }

    @Test
    void 설정_객체를_출력해도_개인키가_나오지_않는다() {
        run(CURRENT, "")
                .run(context -> assertThat(context.getBean(JwtProperties.class).toString())
                        .doesNotContain(CURRENT));
    }

    private ApplicationContextRunner run(String privateKey, String additionalPublicKeys) {
        return runner.withPropertyValues(
                "app.auth.jwt.private-key=" + privateKey,
                "app.auth.jwt.additional-public-keys=" + additionalPublicKeys);
    }

    private void assertFails(String privateKey, String additionalPublicKeys, String message) {
        run(privateKey, additionalPublicKeys).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(message);
            String stackTrace = Throwables.getStackTrace(context.getStartupFailure());
            Stream.of(privateKey, additionalPublicKeys)
                    .filter(key -> !key.isEmpty())
                    .forEach(key -> assertThat(stackTrace).doesNotContain(key));
        });
    }
}
