package com.aiinterview.aiinterviewbackend.interview.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * {@code scoring.finished}의 내용.
 *
 * @param requestId 처리한 {@code scoring.requested}의 {@code eventId}
 * @param score 채점에 실패했으면 null
 */
public record ScoringResult(long sessionId, long qaLogId, UUID requestId, Score score) {

    public record Score(BigDecimal score, String feedback, String summary, List<Tag> intents, List<Tag> emotions) {}

    /** {@code interview_qa_logs}의 {@code answer_intents}·{@code answer_emotions} JSONB 원소와 같은 형태 */
    public record Tag(String text, String expression, String category) {}
}
