package com.aiinterview.aiinterviewbackend.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.global.kafka.ProcessedEvents;
import com.aiinterview.aiinterviewbackend.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code processed_events}로 같은 이벤트를 한 번만 처리하는지 확인한다 (설계 문서 3-3의 3장 2번). */
@IntegrationTest
class ProcessedEventsIntegrationTest {

    @Autowired
    ProcessedEvents processedEvents;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 처음_받은_이벤트만_true이고_같은_이벤트는_false다() {
        UUID eventId = UUID.randomUUID();

        assertThat(mark(eventId, "group-a")).isTrue();
        assertThat(mark(eventId, "group-a")).isFalse();
    }

    @Test
    void Consumer_Group이_다르면_따로_기록한다() {
        UUID eventId = UUID.randomUUID();

        assertThat(mark(eventId, "group-a")).isTrue();
        assertThat(mark(eventId, "group-b")).isTrue();
    }

    @Test
    void 처리가_롤백되면_기록도_롤백돼_다시_처리할_수_있다() {
        UUID eventId = UUID.randomUUID();

        transactionTemplate.executeWithoutResult(tx -> {
            processedEvents.markProcessed(eventId, "group-a");
            tx.setRollbackOnly();
        });

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM processed_events WHERE event_id = ?", Integer.class, eventId))
                .isZero();
        assertThat(mark(eventId, "group-a")).isTrue();
    }

    @Test
    void 트랜잭션_밖에서_호출하면_거절한다() {
        assertThatThrownBy(() -> processedEvents.markProcessed(UUID.randomUUID(), "group-a"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private boolean mark(UUID eventId, String group) {
        return transactionTemplate.execute(tx -> processedEvents.markProcessed(eventId, group));
    }
}
