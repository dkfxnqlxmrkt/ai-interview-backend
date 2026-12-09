package com.aiinterview.aiinterviewbackend.interview.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InterviewReportRepository extends JpaRepository<InterviewReport, Long> {

    Optional<InterviewReport> findBySessionId(Long sessionId);
}
