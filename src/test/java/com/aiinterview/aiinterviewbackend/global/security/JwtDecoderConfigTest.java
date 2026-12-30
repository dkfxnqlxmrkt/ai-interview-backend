package com.aiinterview.aiinterviewbackend.global.security;

import static com.aiinterview.aiinterviewbackend.support.AccountStub.claims;
import static com.aiinterview.aiinterviewbackend.support.AccountStub.generateKey;
import static com.aiinterview.aiinterviewbackend.support.AccountStub.serveKeys;
import static com.aiinterview.aiinterviewbackend.support.AccountStub.token;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import com.aiinterview.aiinterviewbackend.support.AccountStub;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.jwk.RSAKey;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * 계정 서비스의 공개키를 새로 받고, 받지 못할 때 마지막 키를 더 쓰는 규칙 (설계 문서 3-2의 1-1). 시간은 짧은 설정값으로 줄인다.
 *
 * <p>{@link BadJwtException}은 401(잘못된 토큰), 그 밖의 {@link JwtException}은 500(확인할 수 없음)이 된다.
 */
@ExtendWith(OutputCaptureExtension.class)
class JwtDecoderConfigTest {

    static final RSAKey KEY = AccountStub.KEY;
    static final Duration LONG = Duration.ofHours(1);

    final WireMockServer account = new WireMockServer(options().dynamicPort());

    @BeforeEach
    void startAccount() {
        account.start();
        serveKeys(account, KEY);
    }

    @AfterEach
    void stopAccount() {
        account.stop();
    }

    @Test
    void 기본_설정은_5분마다_새로_받고_1시간까지_더_쓴다() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addLast(new MapPropertySource("env", Map.of("ACCOUNT_BASE_URL", "http://account:8080")));
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);

        assertThat(Binder.get(environment)
                        .bind("app.account", AccountProperties.class)
                        .get())
                .isEqualTo(new AccountProperties(
                        "http://account:8080",
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(3),
                        Duration.ofMinutes(5),
                        Duration.ofHours(1)));
    }

    @Test
    void 갱신_간격_안에는_받아_둔_키로_확인한다() throws Exception {
        JwtDecoder decoder = decoder(Duration.ofMinutes(5), LONG);

        for (int i = 0; i < 3; i++) {
            assertThat(decoder.decode(token(42)).getSubject()).isEqualTo("42");
        }

        account.verify(1, getRequestedFor(urlEqualTo(AccountStub.JWKS_PATH)));
    }

    @Test
    void 갱신할_때가_지났는데_계정이_꺼져_있으면_마지막_키로_확인한다(CapturedOutput output) throws Exception {
        JwtDecoder decoder = decoder(Duration.ofMillis(300), LONG);
        decoder.decode(token(42));

        account.stop();
        Thread.sleep(400);

        assertThat(decoder.decode(token(42)).getSubject()).isEqualTo("42");
        assertThat(output).contains("JWKS refresh failed, using last known keys.");
    }

    @Test
    void 더_쓰는_시간도_지나면_확인하지_못하고_계정이_돌아오면_다시_확인한다() throws Exception {
        Duration tolerance = Duration.ofSeconds(1);
        JwtDecoder decoder = decoder(Duration.ofMillis(200), tolerance);
        String token = token(42);
        long start = System.nanoTime();
        decoder.decode(token);
        int port = account.port();
        account.stop();

        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(20))
                .untilAsserted(() -> assertThat(catchThrowable(() -> decoder.decode(token)))
                        .isInstanceOf(JwtException.class)
                        .isNotInstanceOf(BadJwtException.class));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(tolerance);

        WireMockServer recovered = new WireMockServer(options().port(port));
        recovered.start();
        try {
            serveKeys(recovered, KEY);
            await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> decoder.decode(token) != null);
        } finally {
            recovered.stop();
        }
    }

    @Test
    void 모르는_kid가_오면_기다리지_않고_새_키를_받아_확인한다() throws Exception {
        JwtDecoder decoder = decoder(Duration.ofMinutes(5), LONG);
        decoder.decode(token(42));
        RSAKey added = generateKey();
        serveKeys(account, KEY, added);

        assertThat(decoder.decode(token(added, claims(43))).getSubject()).isEqualTo("43");
        assertThat(decoder.decode(token(42)).getSubject()).isEqualTo("42");
    }

    @Test
    void 새로_받은_목록에서_빠진_키의_토큰은_거절한다() throws Exception {
        JwtDecoder decoder = decoder(Duration.ofMillis(300), LONG);
        decoder.decode(token(42));
        RSAKey next = generateKey();
        serveKeys(account, next);
        Thread.sleep(400);

        assertThatThrownBy(() -> decoder.decode(token(42))).isInstanceOf(BadJwtException.class);
        assertThat(decoder.decode(token(next, claims(43))).getSubject()).isEqualTo("43");
    }

    @Test
    void 모르는_kid가_계속_와도_두_번만_받고_모두_잘못된_토큰으로_거절한다() throws Exception {
        JwtDecoder decoder = decoder(Duration.ofMinutes(5), LONG);
        decoder.decode(token(42));
        String unknown = token(generateKey(), claims(42));

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> decoder.decode(unknown)).isInstanceOf(BadJwtException.class);
        }

        account.verify(2, getRequestedFor(urlEqualTo(AccountStub.JWKS_PATH)));
        assertThat(decoder.decode(token(42)).getSubject()).isEqualTo("42");
    }

    @Test
    void 한_번도_키를_받지_못했으면_횟수_제한에_걸려도_잘못된_토큰으로_보지_않는다() throws Exception {
        JwtDecoder decoder = decoder(Duration.ofMinutes(5), LONG);
        account.stop();

        for (int i = 0; i < 4; i++) {
            assertThat(catchThrowable(() -> decoder.decode(token(42))))
                    .isInstanceOf(JwtException.class)
                    .isNotInstanceOf(BadJwtException.class);
        }
    }

    private JwtDecoder decoder(Duration refreshInterval, Duration outageTolerance) throws Exception {
        return new JwtDecoderConfig()
                .jwtDecoder(new AccountProperties(
                        account.baseUrl(),
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(3),
                        refreshInterval,
                        outageTolerance));
    }
}
