package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.FirstQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.NextQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerClient;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 면접 세션 생성과 질문 출제 (설계 문서 3-2의 2장).
 *
 * <p>AI Worker 호출은 트랜잭션 밖에서 하고, 응답을 받은 뒤 {@link InterviewTxService}의 짧은 트랜잭션으로 저장한다.
 * AI Worker가 실패하면 세션·문항은 저장되지 않는다.
 */
@Service
@RequiredArgsConstructor
public class InterviewService {

    private final InterviewTxService txService;
    private final AiWorkerClient aiWorkerClient;
    private final InterviewProperties properties;

    public SessionCreatedResponse createSession(Long userId, Occupation occupation, Experience experience) {
        int maxQuestions = properties.maxQuestions();
        List<String> previousQuestions = txService.findPreviousQuestions(userId, occupation, experience);
        GeneratedQuestion question =
                aiWorkerClient.firstQuestion(new FirstQuestionRequest(occupation, experience, previousQuestions));
        return txService.createSession(userId, occupation, experience, question, maxQuestions);
    }

    public QuestionResponse nextQuestion(Long userId, Long sessionId) {
        int maxQuestions = properties.maxQuestions();
        NextQuestionRequest request = txService.prepareNextQuestion(userId, sessionId, maxQuestions);
        GeneratedQuestion question = aiWorkerClient.nextQuestion(request);
        return txService.appendQuestion(userId, sessionId, request.nextStep(), question, maxQuestions);
    }

    /** 답변을 저장한다. 채점은 비동기(Kafka {@code answer.submitted})로 하므로 AI Worker를 호출하지 않는다. */
    public void submitAnswer(Long userId, Long sessionId, Long qaLogId, String answerText, int answerTimeSec) {
        txService.submitAnswer(userId, sessionId, qaLogId, answerText, answerTimeSec);
    }

    /** 면접을 종료하고 종합 리포트 생성을 요청한다. 분석 중에 다시 호출하면 재분석 요청으로 처리한다. */
    public SessionFinishedResponse finish(Long userId, Long sessionId) {
        return txService.finish(userId, sessionId, properties.reanalysisInterval());
    }
}
