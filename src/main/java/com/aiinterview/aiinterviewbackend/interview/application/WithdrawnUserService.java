package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.global.kafka.EventOutbox;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 탈퇴한 회원의 면접 기록 삭제와 면접 시작 차단 (설계 문서 2-1의 5-5). 회원 테이블을 보지 않고, 받은 탈퇴 번호({@code withdrawn_users})로
 * 판단한다.
 *
 * <p>면접 시작과 탈퇴 처리는 같은 회원 번호의 advisory lock을 잡고 순서대로 한다. 시작이 먼저면 탈퇴 처리가 그 면접까지 지우고, 탈퇴 처리가 먼저면 시작이
 * 거절된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WithdrawnUserService {

    private final JdbcTemplate jdbcTemplate;
    private final EventOutbox outbox;

    /**
     * 탈퇴 번호를 적고 그 회원의 면접과 아직 보내지 않은 이벤트(답변 원문이 들어 있다)를 모두 지운다. 문답·리포트는 CASCADE로 함께 지워진다. 여러 번 불러도
     * 결과가 같다.
     *
     * <p>잠금을 오래 기다리면 실패로 끝내 재시도한다. Consumer가 {@code max.poll.interval.ms}를 넘기지 않게 하기 위해서다.
     */
    @Transactional(timeout = 30)
    public void deleteInterviews(Long userId) {
        lock(userId);
        jdbcTemplate.update("INSERT INTO withdrawn_users (user_idx) VALUES (?) ON CONFLICT DO NOTHING", userId);
        List<String> sessionIds = jdbcTemplate.queryForList(
                "DELETE FROM interview_sessions WHERE user_idx = ? RETURNING idx::text", String.class, userId);
        // 이벤트는 세션 행을 잠근 트랜잭션만 저장한다. 위 삭제가 그 커밋을 기다리므로, 삭제한 뒤에 지워야 남지 않는다.
        outbox.delete(List.of(KafkaTopics.SCORING_REQUESTED, KafkaTopics.REPORT_REQUESTED), sessionIds);
        outbox.delete(List.of(KafkaTopics.REPORT_GENERATED), List.of(userId.toString()));
        log.info("Interviews of withdrawn user deleted. userId={}, sessions={}", userId, sessionIds.size());
    }

    /** 면접을 만드는 트랜잭션 안에서 부른다. 커밋할 때까지 이 회원의 탈퇴 처리를 기다리게 한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNotWithdrawn(Long userId) {
        lock(userId);
        Boolean withdrawn = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM withdrawn_users WHERE user_idx = ?)", Boolean.class, userId);
        if (Boolean.TRUE.equals(withdrawn)) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
    }

    /** 트랜잭션이 끝나면 풀린다. AI Worker는 int 두 개짜리 키를 쓰는데, PostgreSQL은 bigint 키와 다른 공간으로 다뤄 겹치지 않는다. */
    private void lock(Long userId) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(?)", rs -> {}, userId);
    }
}
