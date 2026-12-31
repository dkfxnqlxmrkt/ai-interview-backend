package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.kafka.EventOutbox;
import com.aiinterview.aiinterviewbackend.global.kafka.KafkaTopics;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 분석이 오래 멈춘 세션을 {@code FAILED}로 정리한다 (설계 문서 3-3의 4-4).
 *
 * <p>조회와 변경을 조건부 {@code UPDATE ... RETURNING} 한 문장으로 한다. AI Worker가 같은 세션을 동시에 {@code COMPLETED}로 바꾸거나
 * 사용자가 {@code finish}를 다시 호출해 {@code finished_at}을 갱신해도, 행 잠금이 풀린 뒤 조건을 다시 확인하므로 한쪽만 반영된다. 사용자는 실패
 * 화면에서 {@code finish}를 다시 호출해 재분석을 요청할 수 있다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTimeoutService {

    private final JdbcTemplate jdbcTemplate;
    private final EventOutbox outbox;
    private final InterviewProperties properties;

    private record TimedOut(long sessionId, long userId) {}

    /**
     * 실패 알림({@code report.generated} {@code FAILED})은 상태 변경과 같은 트랜잭션에서 아웃박스에 저장한다.
     *
     * @return {@code FAILED}로 바꾼 세션 수
     */
    @Transactional
    public int failTimedOutSessions(LocalDateTime now) {
        LocalDateTime cutoff = now.minus(properties.analysisTimeout());
        List<TimedOut> timedOut = jdbcTemplate.query(
                """
                UPDATE interview_sessions SET status = 'FAILED'
                 WHERE status = 'ANALYZING' AND finished_at < ?
                RETURNING idx, user_idx
                """,
                (rs, rowNum) -> new TimedOut(rs.getLong("idx"), rs.getLong("user_idx")),
                Timestamp.valueOf(cutoff));
        timedOut.forEach(session -> {
            log.warn("Analysis timed out, session marked FAILED. sessionId={}", session.sessionId());
            outbox.save(
                    KafkaTopics.REPORT_GENERATED,
                    String.valueOf(session.userId()),
                    ReportGeneratedPayload.failed(session.sessionId(), session.userId()));
        });
        return timedOut.size();
    }
}
