package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.global.api.PageResponse;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.interview.domain.IdealAnswerSummary;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLogRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReport;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReportRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSessionRepository;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 면접 이력·세션 상세·종합 리포트 조회 (설계 문서 3-2의 2장). 다른 사용자의 세션은 404 SESSION_NOT_FOUND로 숨긴다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InterviewQueryService {

    private final InterviewSessionRepository sessionRepository;
    private final InterviewQaLogRepository qaLogRepository;
    private final InterviewReportRepository reportRepository;
    private final InterviewProperties properties;

    /** 내 세션 목록. 생성일 내림차순. */
    public PageResponse<SessionSummaryResponse> getSessions(Long userId, int page, int size) {
        LocalDateTime now = LocalDateTime.now();
        return PageResponse.of(
                sessionRepository.findSummariesByUserId(userId, PageRequest.of(page, size)),
                summary -> SessionSummaryResponse.of(summary, summary.statusAt(now, properties.resumeLimit())));
    }

    public SessionDetailResponse getSession(Long userId, Long sessionId) {
        InterviewSession session = findSession(userId, sessionId);
        return SessionDetailResponse.of(
                session, qaLogRepository.findBySessionIdOrderByStepAsc(sessionId), properties, LocalDateTime.now());
    }

    /** 리포트 행이 없으면 상태와 관계없이 409 REPORT_NOT_READY. */
    public ReportResponse getReport(Long userId, Long sessionId) {
        findSession(userId, sessionId);
        InterviewReport report = reportRepository
                .findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_READY));
        Map<Long, String> idealAnswerSummaries = qaLogRepository.findIdealAnswerSummaries(sessionId).stream()
                .filter(summary -> summary.getAnswerSummary() != null)
                .collect(Collectors.toMap(IdealAnswerSummary::getQaLogId, IdealAnswerSummary::getAnswerSummary));
        return ReportResponse.of(
                report, qaLogRepository.findBySessionIdOrderByStepAsc(sessionId), idealAnswerSummaries);
    }

    private InterviewSession findSession(Long userId, Long sessionId) {
        return sessionRepository
                .findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
    }
}
