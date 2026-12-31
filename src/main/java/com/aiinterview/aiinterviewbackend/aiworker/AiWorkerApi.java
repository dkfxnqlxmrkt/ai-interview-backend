package com.aiinterview.aiinterviewbackend.aiworker;

import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import java.util.List;

/** AI Worker 내부 API 요청·응답 형식 (설계 문서 3-2의 3장). */
public final class AiWorkerApi {

    private AiWorkerApi() {}

    /** {@code POST /ai/v1/questions/first} 요청. {@code previousQuestions}는 지난 면접의 본질문 (최근 순, 없으면 빈 목록) */
    public record FirstQuestionRequest(Occupation occupation, Experience experience, List<String> previousQuestions) {}

    /** {@code POST /ai/v1/questions/next} 요청. {@code previousQuestions}에 현재 세션의 문항은 넣지 않는다. */
    public record NextQuestionRequest(
            Long sessionId,
            Occupation occupation,
            Experience experience,
            int nextStep,
            int maxQuestions,
            List<QaHistoryItem> qaHistory,
            List<String> previousQuestions) {}

    /** 이전 문답. {@code answerText}가 빈 문자열이면 무응답 */
    public record QaHistoryItem(int step, QuestionType questionType, String questionText, String answerText) {}

    /**
     * 질문 응답.
     *
     * @param knowledgeId 근거가 된 {@code interview_knowledge.idx}. 없으면 null
     * @param idealAnswerSummary 근거 지식의 모범 답안 요약. 없거나 응답에 필드가 없으면 null
     */
    public record GeneratedQuestion(
            QuestionType questionType, String questionText, Long knowledgeId, String idealAnswerSummary) {}
}
