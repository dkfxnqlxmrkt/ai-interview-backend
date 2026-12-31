package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewTxService;
import com.aiinterview.aiinterviewbackend.interview.application.WithdrawnUserService;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 면접 시작과 탈퇴 처리가 겹쳐도 탈퇴한 회원의 면접이 남지 않는지 두 순서 모두 확인한다 (설계 문서 2-1의 5-5). */
@IntegrationTest
class WithdrawnUserConcurrencyIntegrationTest {

    @Autowired
    InterviewTxService interviewTxService;

    @Autowired
    WithdrawnUserService withdrawnUserService;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    JdbcTemplate jdbcTemplate;

    final long userId = 1_000_000_000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000_000L);

    @Test
    void 면접_시작이_먼저면_탈퇴_처리가_기다렸다가_그_면접까지_지운다() throws Exception {
        CompletableFuture<Void> withdrawal = transactionTemplate.execute(tx -> {
            startInterview();
            CompletableFuture<Void> waiting =
                    CompletableFuture.runAsync(() -> withdrawnUserService.deleteInterviews(userId));
            awaitBlockedOnUserLock();
            return waiting;
        });

        withdrawal.get(10, TimeUnit.SECONDS);
        assertThat(interviews()).isZero();
    }

    @Test
    void 탈퇴_처리가_먼저면_면접_시작이_기다렸다가_거절된다() throws Exception {
        CompletableFuture<Throwable> start = transactionTemplate.execute(tx -> {
            withdrawnUserService.deleteInterviews(userId);
            CompletableFuture<Throwable> waiting =
                    CompletableFuture.runAsync(this::startInterview).handle((result, ex) -> ex);
            awaitBlockedOnUserLock();
            return waiting;
        });

        assertThat(start.get(10, TimeUnit.SECONDS).getCause())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
        assertThat(interviews()).isZero();
    }

    private void startInterview() {
        interviewTxService.createSession(
                userId, Occupation.ICT, Experience.NEW, new GeneratedQuestion(QuestionType.MAIN, "질문", null, null), 5);
    }

    /** 다른 스레드가 이 회원의 잠금을 기다릴 때까지 본다. bigint 키는 {@code pg_locks}의 classid(상위 32비트)·objid(하위 32비트)에 나뉜다. */
    private void awaitBlockedOnUserLock() {
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbcTemplate.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_locks
                                        WHERE locktype = 'advisory' AND NOT granted
                                          AND (classid::bigint << 32) | objid::bigint = ?)
                        """, Boolean.class, userId));
    }

    private int interviews() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_sessions WHERE user_idx = ?", Integer.class, userId);
    }
}
