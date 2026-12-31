package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.support.WithdrawalPipelineTest;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 새 이벤트 흐름을 끈 상태(기본값). 옛 이벤트만 나가고, 켰을 때 보낸 요청의 결과는 계속 처리한다. */
@WithdrawalPipelineTest
class EventFlowDisabledIntegrationTest extends AnalysisFlowTestSupport {

    @Test
    void 끄면_옛_이벤트만_나간다() {
        answerQuestions(2);
        finish();

        assertThat(received("answer.submitted", sessionId, 2)).hasSize(2);
        assertThat(received("interview.completed", sessionId, 1)).hasSize(1);
        assertThat(pendingScoringRequests()).isEmpty();
        assertThat(pendingReportRequests()).isEmpty();
        assertThat(scoringRequestId(1)).isNull();
        assertThat(analysisStatus(1)).isEqualTo("PENDING");
    }

    @Test
    void 끈_상태에서도_이미_보낸_요청의_결과를_저장하고_리포트까지_진행한다() {
        answerQuestions(2);
        // 켜져 있을 때 요청한 문항
        UUID first = requestedBefore(1);
        UUID second = requestedBefore(2);
        finish();

        send("scoring.finished", scoringFailed(1, first));
        eventually(() -> assertThat(scoringRequestId(1)).as("한 번 더 요청").isNotEqualTo(first));
        send("scoring.finished", scoringCompleted(1, scoringRequestId(1), 80));
        send("scoring.finished", scoringCompleted(2, second, 70));
        eventually(() -> assertThat(reportRequestId()).isNotNull());
        eventOutbox.publishPending();
        assertThat(received("scoring.requested", sessionId, 1)).hasSize(1);
        assertThat(received("report.requested", sessionId, 1)).hasSize(1);
        send("report.finished", reportCompleted(reportRequestId()));

        eventually(() -> assertThat(sessionStatus()).isEqualTo("COMPLETED"));
        eventOutbox.publishPending();
        assertThat(received("report.generated", userId, 1)).hasSize(1);
    }

    private UUID requestedBefore(int step) {
        UUID requestId = UUID.randomUUID();
        jdbcTemplate.update(
                "UPDATE interview_qa_logs SET scoring_request_id = ?, scoring_requested_at = ?,"
                        + " analysis_status = 'ANALYZING' WHERE idx = ?",
                requestId,
                LocalDateTime.now(),
                qaLogId(step));
        return requestId;
    }
}
