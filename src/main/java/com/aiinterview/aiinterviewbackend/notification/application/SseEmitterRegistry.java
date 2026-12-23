package com.aiinterview.aiinterviewbackend.notification.application;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

/**
 * 사용자별 SSE 연결을 관리한다 (설계 문서 3-2의 2-3). 한 사용자가 여러 탭에서 연결할 수 있고, 이벤트는 모든 연결에 보낸다.
 *
 * <p>Core API는 1개 인스턴스로 고정하므로 메모리에만 둔다 (설계 문서 3-3의 5장). 연결이 끝나거나(완료·타임아웃·오류) 보내기에 실패하면 목록에서
 * 뺀다.
 */
@Slf4j
@Component
public class SseEmitterRegistry {

    public static final String CONNECTED = "CONNECTED";

    private final Map<Long, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final NotificationProperties properties;

    public SseEmitterRegistry(NotificationProperties properties) {
        this.properties = properties;
    }

    /** 새 연결을 등록하고 {@code CONNECTED} 이벤트를 보낸다. */
    public SseEmitter connect(Long userId) {
        SseEmitter emitter = new SseEmitter(properties.sse().timeout().toMillis());
        // 목록 조회와 추가를 한 번에 한다. 나눠 하면 그 사이 remove()가 빈 목록을 맵에서 지워, 새 연결이 맵에 없는 목록에 들어갈 수 있다.
        emitters.compute(userId, (id, userEmitters) -> {
            Set<SseEmitter> target = userEmitters != null ? userEmitters : ConcurrentHashMap.newKeySet();
            target.add(emitter);
            return target;
        });
        emitter.onCompletion(() -> remove(userId, emitter));
        // 타임아웃 시 직접 완료해야 MVC가 AsyncRequestTimeoutException(503)으로 처리하지 않는다. 클라이언트는 재연결한다.
        emitter.onTimeout(emitter::complete);
        emitter.onError(ex -> remove(userId, emitter));
        send(userId, emitter, SseEmitter.event().name(CONNECTED).data(Map.of()));
        return emitter;
    }

    /** 사용자의 모든 연결에 이벤트를 보낸다. 연결이 없으면 보내지 않는다. */
    public void send(Long userId, String eventName, String eventId, Object data) {
        Set<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null) {
            log.debug("No SSE connection. userId={}, event={}", userId, eventName);
            return;
        }
        for (SseEmitter emitter : userEmitters) {
            send(userId, emitter, SseEmitter.event().id(eventId).name(eventName).data(data));
        }
    }

    /** 사용자의 모든 연결을 닫는다. */
    public void disconnect(Long userId) {
        Set<SseEmitter> userEmitters = emitters.remove(userId);
        if (userEmitters != null) {
            userEmitters.forEach(SseEmitter::complete);
        }
    }

    /** 모든 연결에 하트비트(주석 라인)를 보내 프록시가 유휴 연결을 끊지 않게 한다. 끊긴 연결은 이때 정리된다. */
    public void sendHeartbeat() {
        emitters.forEach((userId, userEmitters) -> {
            for (SseEmitter emitter : userEmitters) {
                send(userId, emitter, SseEmitter.event().comment("heartbeat"));
            }
        });
    }

    /** 현재 연결 수 (테스트·모니터링용) */
    public int connectionCount(Long userId) {
        Set<SseEmitter> userEmitters = emitters.get(userId);
        return userEmitters == null ? 0 : userEmitters.size();
    }

    /**
     * 보내기에 실패한 연결은 목록에서만 뺀다. 클라이언트가 이미 끊었으므로 완료 처리는 서블릿 컨테이너의 오류 알림으로 MVC가 한다.
     */
    private void send(Long userId, SseEmitter emitter, SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException ex) {
            log.debug("SSE send failed, removing connection. userId={}: {}", userId, ex.getMessage());
            remove(userId, emitter);
        }
    }

    private void remove(Long userId, SseEmitter emitter) {
        emitters.computeIfPresent(userId, (id, userEmitters) -> {
            userEmitters.remove(emitter);
            return userEmitters.isEmpty() ? null : userEmitters;
        });
    }
}
