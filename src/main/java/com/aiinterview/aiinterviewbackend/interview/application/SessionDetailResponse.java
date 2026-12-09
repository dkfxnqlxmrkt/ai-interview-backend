package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.AnalysisStatus;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 세션 상세 (설계 문서 3-2의 2-2). SSE 알림을 놓쳤을 때 상태를 확인하는 폴백으로도 쓴다.
 *
 * <p>실전 모드: 세션이 {@code COMPLETED}가 되기 전에는 문항별 점수·피드백을 null로 내려준다.
 */
public record SessionDetailResponse(
        Long sessionId,
        Occupation occupation,
        Experience experience,
        SessionStatus status,
        LocalDateTime createdAt,
        LocalDateTime finishedAt,
        LocalDateTime completedAt,
        List<QaLogResponse> qaLogs) {

    public record QaLogResponse(
            Long qaLogId,
            int step,
            QuestionType questionType,
            String questionText,
            String answerText,
            int answerTimeSec,
            AnalysisStatus analysisStatus,
            BigDecimal score,
            String aiFeedback) {}

    static SessionDetailResponse of(InterviewSession session, List<InterviewQaLog> qaLogs) {
        boolean revealFeedback = session.getStatus() == SessionStatus.COMPLETED;
        return new SessionDetailResponse(
                session.getId(),
                session.getOccupation(),
                session.getExperience(),
                session.getStatus(),
                session.getCreatedAt(),
                session.getFinishedAt(),
                session.getCompletedAt(),
                qaLogs.stream()
                        .map(qaLog -> new QaLogResponse(
                                qaLog.getId(),
                                qaLog.getStep(),
                                qaLog.getQuestionType(),
                                qaLog.getQuestionText(),
                                qaLog.getAnswerText(),
                                qaLog.getAnswerTimeSec(),
                                qaLog.getAnalysisStatus(),
                                revealFeedback ? qaLog.getScore() : null,
                                revealFeedback ? qaLog.getAiFeedback() : null))
                        .toList());
    }
}
