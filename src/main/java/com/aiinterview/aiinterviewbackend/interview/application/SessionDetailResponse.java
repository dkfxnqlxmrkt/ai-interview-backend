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
 * 세션 상세 (설계 문서 3-2의 2-2). 면접 화면의 진행 상태 복구와, SSE 알림을 놓쳤을 때 상태를 확인하는 폴백에 쓴다.
 *
 * <p>실전 모드: 세션이 {@code COMPLETED}가 되기 전에는 문항별 점수·피드백을 null로 내려준다.
 *
 * @param status 이어하기 제한이 지난 {@code IN_PROGRESS} 세션은 {@code ABANDONED}
 * @param maxQuestions 세션당 최대 문항 수. 모든 상태에서 내려준다.
 * @param answerRemainingSec 현재 문항(마지막 문항이며 미답변)의 남은 답변 시간(초). 시간이 끝났으면 0, {@code IN_PROGRESS}가 아니거나 마지막 문항에
 *     답변했으면 null
 */
public record SessionDetailResponse(
        Long sessionId,
        Occupation occupation,
        Experience experience,
        SessionStatus status,
        int maxQuestions,
        Integer answerRemainingSec,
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

    static SessionDetailResponse of(
            InterviewSession session, List<InterviewQaLog> qaLogs, InterviewProperties properties, LocalDateTime now) {
        SessionStatus status = session.statusAt(now, properties.resumeLimit());
        boolean revealFeedback = status == SessionStatus.COMPLETED;
        boolean awaitingAnswer = status == SessionStatus.IN_PROGRESS
                && !qaLogs.isEmpty()
                && !qaLogs.getLast().isAnswered();
        return new SessionDetailResponse(
                session.getId(),
                session.getOccupation(),
                session.getExperience(),
                status,
                properties.maxQuestions(),
                awaitingAnswer ? qaLogs.getLast().answerRemainingSec(now, properties.answerTimeLimit()) : null,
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
