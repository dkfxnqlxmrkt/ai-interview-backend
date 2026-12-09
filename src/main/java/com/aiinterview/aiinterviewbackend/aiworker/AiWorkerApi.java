package com.aiinterview.aiinterviewbackend.aiworker;

import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import java.util.List;

/** AI Worker 내부 API 요청·응답 형식 (설계 문서 3-2의 3장). */
public final class AiWorkerApi {

    private AiWorkerApi() {}

    /** {@code POST /ai/v1/questions/first} 요청 */
    public record FirstQuestionRequest(Occupation occupation, Experience experience) {}

    /** {@code POST /ai/v1/questions/next} 요청 */
    public record NextQuestionRequest(
            Long sessionId,
            Occupation occupation,
            Experience experience,
            int nextStep,
            int maxQuestions,
            List<QaHistoryItem> qaHistory) {}

    /** 이전 문답. {@code answerText}가 빈 문자열이면 무응답 */
    public record QaHistoryItem(int step, QuestionType questionType, String questionText, String answerText) {}

    /** 질문 응답. {@code knowledgeId}는 근거가 된 {@code interview_knowledge.idx} (없으면 null) */
    public record GeneratedQuestion(QuestionType questionType, String questionText, Long knowledgeId) {}
}
