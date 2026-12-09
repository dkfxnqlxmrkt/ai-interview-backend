package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.AnalysisStatus;
import com.aiinterview.aiinterviewbackend.interview.domain.CategoryScores;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewReport;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 종합 코칭 리포트 (설계 문서 3-2의 2-2). {@code SKIPPED} 문항도 {@code items}에 포함하며 점수·피드백은 null이다. */
public record ReportResponse(
        Long reportId,
        Long sessionId,
        BigDecimal totalScore,
        CategoryScores categoryScores,
        String overallFeedback,
        List<String> strengths,
        List<String> weaknesses,
        LocalDateTime createdAt,
        List<ItemResponse> items) {

    /** @param idealAnswerSummary 문항이 근거로 삼은 모범 답안 요약. 근거가 없으면 null */
    public record ItemResponse(
            int step,
            QuestionType questionType,
            String questionText,
            String answerText,
            AnalysisStatus analysisStatus,
            BigDecimal score,
            String aiFeedback,
            String idealAnswerSummary) {}

    /** @param idealAnswerSummaries 문항 ID → 모범 답안 요약 */
    static ReportResponse of(
            InterviewReport report, List<InterviewQaLog> qaLogs, Map<Long, String> idealAnswerSummaries) {
        return new ReportResponse(
                report.getId(),
                report.getSessionId(),
                report.getTotalScore(),
                report.getCategoryScores(),
                report.getOverallFeedback(),
                report.getStrengths(),
                report.getWeaknesses(),
                report.getCreatedAt(),
                qaLogs.stream()
                        .map(qaLog -> new ItemResponse(
                                qaLog.getStep(),
                                qaLog.getQuestionType(),
                                qaLog.getQuestionText(),
                                qaLog.getAnswerText(),
                                qaLog.getAnalysisStatus(),
                                qaLog.getScore(),
                                qaLog.getAiFeedback(),
                                idealAnswerSummaries.get(qaLog.getId())))
                        .toList());
    }
}
