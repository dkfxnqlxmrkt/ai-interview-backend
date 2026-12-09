package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;

/** 출제된 질문. 답변 제출 시 {@code qaLogId}를 함께 보낸다. */
public record QuestionResponse(Long qaLogId, int step, QuestionType questionType, String questionText) {

    public static QuestionResponse from(InterviewQaLog qaLog) {
        return new QuestionResponse(qaLog.getId(), qaLog.getStep(), qaLog.getQuestionType(), qaLog.getQuestionText());
    }
}
