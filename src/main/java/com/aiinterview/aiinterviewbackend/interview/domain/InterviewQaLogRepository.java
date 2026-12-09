package com.aiinterview.aiinterviewbackend.interview.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InterviewQaLogRepository extends JpaRepository<InterviewQaLog, Long> {

    List<InterviewQaLog> findBySessionIdOrderByStepAsc(Long sessionId);

    /** 세션에 속한 문항만 조회한다. 다른 세션의 문항 ID는 없는 것으로 취급한다. */
    Optional<InterviewQaLog> findByIdAndSessionId(Long id, Long sessionId);

    /**
     * 아직 답변하지 않은 문항에만 답변을 기록한다({@code answer_text IS NULL} 조건부 갱신).
     *
     * <p>엔티티 더티 체킹을 쓰지 않으므로 AI Worker가 쓰는 {@code analysis_status} 등 다른 컬럼은 건드리지 않는다.
     *
     * @return 갱신된 행 수. 0이면 이미 답변한 문항이다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE InterviewQaLog q
               SET q.answerText = :answerText, q.answerWordCount = :answerWordCount, q.answerTimeSec = :answerTimeSec
             WHERE q.id = :id AND q.answerText IS NULL
            """)
    int submitAnswer(Long id, String answerText, int answerWordCount, int answerTimeSec);
}
