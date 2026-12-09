package com.aiinterview.aiinterviewbackend.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.notification.application.NotificationProperties;
import com.aiinterview.aiinterviewbackend.notification.application.SseEmitterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 연결 등록과 제거가 동시에 일어나도 새 연결을 잃지 않는지 확인한다. */
class SseEmitterRegistryTest {

    static final int ITERATIONS = 20_000;

    final SseEmitterRegistry registry = new SseEmitterRegistry(new NotificationProperties(
            "notification-sender",
            new NotificationProperties.Sse(Duration.ofMinutes(30), Duration.ofSeconds(25)),
            new NotificationProperties.Email(false, null, Duration.ofSeconds(1))));

    @Test
    void 끊긴_연결이_빠지는_동안_새로_연결해도_새_연결은_남는다() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Long> lost = new ArrayList<>();
        try {
            for (long userId = 1; userId <= ITERATIONS; userId++) {
                long id = userId;
                // 끝난 연결에 보내면 실패해 목록에서 빠진다. 사용자의 유일한 연결이므로 목록도 맵에서 지워진다.
                SseEmitter closed = registry.connect(id);
                closed.complete();
                CyclicBarrier barrier = new CyclicBarrier(2);
                CompletableFuture<Void> removing = CompletableFuture.runAsync(
                        () -> {
                            await(barrier);
                            registry.send(id, "PING", "1", Map.of());
                        },
                        executor);
                CompletableFuture<Void> connecting = CompletableFuture.runAsync(
                        () -> {
                            await(barrier);
                            registry.connect(id);
                        },
                        executor);
                CompletableFuture.allOf(removing, connecting).join();
                if (registry.connectionCount(id) != 1) {
                    lost.add(id);
                }
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(lost).isEmpty();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
