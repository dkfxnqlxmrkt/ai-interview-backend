package com.aiinterview.aiinterviewbackend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.aiinterview.aiinterviewbackend.auth.application.AuthSchedulingConfig;
import com.aiinterview.aiinterviewbackend.auth.application.TokenService;
import com.aiinterview.aiinterviewbackend.global.config.SchedulingConfig;
import com.aiinterview.aiinterviewbackend.user.application.WithdrawalOutbox;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 통합 테스트는 스케줄링을 끄므로, 켜졌을 때 계정 쪽 주기 작업이 등록되는지 따로 확인한다. */
class AuthSchedulingConfigTest {

    final TokenService tokenService = mock(TokenService.class);
    final WithdrawalOutbox withdrawalOutbox = mock(WithdrawalOutbox.class);

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class, AuthSchedulingConfig.class)
            .withBean(TokenService.class, () -> tokenService)
            .withBean(WithdrawalOutbox.class, () -> withdrawalOutbox);

    @Test
    void 스케줄링이_켜져_있으면_시작할_때_만료_토큰을_정리한다() {
        runner.run(context -> verify(tokenService, timeout(5000)).deleteExpired(any(LocalDateTime.class)));
    }

    @Test
    void 스케줄링이_켜져_있으면_탈퇴_소식을_주기적으로_보낸다() {
        runner.run(context -> verify(withdrawalOutbox, timeout(5000).atLeast(2)).publishPending());
    }

    @Test
    void 스케줄링을_끄면_등록하지_않는다() {
        runner.withPropertyValues("app.scheduling.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AuthSchedulingConfig.class));
    }
}
