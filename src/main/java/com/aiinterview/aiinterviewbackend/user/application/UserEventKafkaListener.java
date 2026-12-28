package com.aiinterview.aiinterviewbackend.user.application;

import com.aiinterview.aiinterviewbackend.global.kafka.KafkaEventPublisher;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import com.aiinterview.aiinterviewbackend.user.domain.UserWithdrawnEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 회원 도메인 이벤트를 DB 커밋이 확정된 뒤에만 Kafka로 발행한다 (설계 문서 3-3의 2-4, 3장). 롤백되면 발행하지 않는다. */
@Component
@RequiredArgsConstructor
public class UserEventKafkaListener {

    static final String USER_WITHDRAWN = "USER_WITHDRAWN";

    private final KafkaEventPublisher publisher;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserWithdrawn(UserWithdrawnEvent event) {
        publisher.publish(KafkaTopics.USER_WITHDRAWN, String.valueOf(event.userId()), USER_WITHDRAWN, event);
    }
}
