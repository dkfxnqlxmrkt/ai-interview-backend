package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.CategoryScores;
import java.util.List;
import java.util.UUID;

/**
 * {@code report.finished}의 내용.
 *
 * @param requestId 처리한 {@code report.requested}의 {@code eventId}
 * @param report 생성에 실패했으면 null
 */
public record ReportResult(long sessionId, UUID requestId, Report report) {

    public record Report(
            CategoryScores categoryScores, String overallFeedback, List<String> strengths, List<String> weaknesses) {}
}
