package com.aiinterview.aiinterviewbackend.interview.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface InterviewSessionRepository extends JpaRepository<InterviewSession, Long> {

    /** 본인 세션만 조회한다. 다른 사용자의 세션은 존재 여부를 숨기기 위해 없는 것으로 취급한다. */
    Optional<InterviewSession> findByIdAndUserId(Long id, Long userId);

    /** 같은 세션에 대한 문항 추가·상태 변경을 직렬화하기 위해 행 잠금({@code SELECT ... FOR UPDATE})을 건다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InterviewSession s WHERE s.id = :id AND s.userId = :userId")
    Optional<InterviewSession> findByIdAndUserIdForUpdate(Long id, Long userId);

    /**
     * 내 세션 목록. 생성일 내림차순, 같은 시각이면 idx 내림차순 ({@code idx_interview_sessions_user_created} 인덱스 사용).
     *
     * <p>리포트 점수와 문항 수를 함께 가져와 세션마다 추가 조회하지 않는다. 정렬은 쿼리에 고정하므로 {@code pageable}의 정렬은 쓰지 않는다.
     */
    @Query(value = """
                    SELECT new com.aiinterview.aiinterviewbackend.interview.domain.SessionSummary(
                               s.id, s.occupation, s.experience, s.status, r.totalScore,
                               (SELECT COUNT(q) FROM InterviewQaLog q WHERE q.sessionId = s.id),
                               s.createdAt, s.completedAt)
                      FROM InterviewSession s
                      LEFT JOIN InterviewReport r ON r.sessionId = s.id
                     WHERE s.userId = :userId
                     ORDER BY s.createdAt DESC, s.id DESC
                    """, countQuery = "SELECT COUNT(s) FROM InterviewSession s WHERE s.userId = :userId")
    Page<SessionSummary> findSummariesByUserId(Long userId, Pageable pageable);
}
