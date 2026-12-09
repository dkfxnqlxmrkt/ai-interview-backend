package com.aiinterview.aiinterviewbackend.interview.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InterviewQaLogRepository extends JpaRepository<InterviewQaLog, Long> {

    List<InterviewQaLog> findBySessionIdOrderByStepAsc(Long sessionId);
}
