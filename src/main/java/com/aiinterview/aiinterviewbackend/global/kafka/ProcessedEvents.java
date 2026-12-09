package com.aiinterview.aiinterviewbackend.global.kafka;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumer 멱등성 판단용 {@code processed_events} 기록 (설계 문서 3-3의 3장 2번).
 *
 * <p>비즈니스 로직과 <b>같은 트랜잭션</b>에서 호출해야 한다. 처리가 롤백되면 기록도 함께 롤백돼 재시도 때 다시 처리된다.
 */
@Component
@RequiredArgsConstructor
public class ProcessedEvents {

    private final JdbcTemplate jdbcTemplate;

    /**
     * 이벤트를 처리했다고 기록한다.
     *
     * @return 처음 받은 이벤트면 {@code true}, 같은 Consumer Group이 이미 처리한 이벤트면 {@code false} (건너뛴다)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId, String consumerGroup) {
        int inserted = jdbcTemplate.update(
                "INSERT INTO processed_events (event_id, consumer_group) VALUES (?, ?) ON CONFLICT DO NOTHING",
                eventId,
                consumerGroup);
        return inserted == 1;
    }
}
