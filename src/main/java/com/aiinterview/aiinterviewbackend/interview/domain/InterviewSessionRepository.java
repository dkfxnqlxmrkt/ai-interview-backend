package com.aiinterview.aiinterviewbackend.interview.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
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
}
