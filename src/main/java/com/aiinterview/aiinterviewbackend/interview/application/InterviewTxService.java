package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.NextQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.QaHistoryItem;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLogRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSessionRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 면접 진행의 DB 트랜잭션 구간. AI Worker 호출을 트랜잭션 밖에 두기 위해 {@link InterviewService}와 나눴다.
 *
 * <p>다음 질문은 읽기 트랜잭션에서 검증한 뒤 AI Worker를 호출하고, 저장 트랜잭션에서 세션 행을 잠근 채 다시 검증한다.
 * 같은 세션에 요청이 동시에 와도 문항은 하나만 추가된다.
 */
@Service
@RequiredArgsConstructor
public class InterviewTxService {

    private final InterviewSessionRepository sessionRepository;
    private final InterviewQaLogRepository qaLogRepository;

    @Transactional
    public SessionCreatedResponse createSession(
            Long userId, Occupation occupation, Experience experience, GeneratedQuestion question, int maxQuestions) {
        InterviewSession session = sessionRepository.save(InterviewSession.start(userId, occupation, experience));
        InterviewQaLog firstQuestion = qaLogRepository.save(InterviewQaLog.question(
                session.getId(), 1, question.questionType(), question.questionText(), question.knowledgeId()));
        return SessionCreatedResponse.of(session, firstQuestion, maxQuestions);
    }

    /** 다음 질문을 요청할 수 있는지 검증하고 AI Worker 요청을 만든다. */
    @Transactional(readOnly = true)
    public NextQuestionRequest prepareNextQuestion(Long userId, Long sessionId, int maxQuestions) {
        InterviewSession session = sessionRepository
                .findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
        List<InterviewQaLog> qaLogs = qaLogRepository.findBySessionIdOrderByStepAsc(sessionId);
        int nextStep = validateNextQuestion(session, qaLogs, maxQuestions);
        List<QaHistoryItem> history = qaLogs.stream()
                .map(qaLog -> new QaHistoryItem(
                        qaLog.getStep(), qaLog.getQuestionType(), qaLog.getQuestionText(), qaLog.getAnswerText()))
                .toList();
        return new NextQuestionRequest(
                sessionId, session.getOccupation(), session.getExperience(), nextStep, maxQuestions, history);
    }

    /** AI Worker가 만든 질문을 {@code nextStep} 문항으로 저장한다. 그 사이 상태가 바뀌었으면 409로 거절한다. */
    @Transactional
    public QuestionResponse appendQuestion(
            Long userId, Long sessionId, int nextStep, GeneratedQuestion question, int maxQuestions) {
        InterviewSession session = sessionRepository
                .findByIdAndUserIdForUpdate(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
        List<InterviewQaLog> qaLogs = qaLogRepository.findBySessionIdOrderByStepAsc(sessionId);
        if (validateNextQuestion(session, qaLogs, maxQuestions) != nextStep) {
            // 검증 이후 다른 요청이 먼저 문항을 추가한 경우. 새 문항은 아직 답변 전이다.
            throw new BusinessException(ErrorCode.PREVIOUS_ANSWER_REQUIRED);
        }
        InterviewQaLog saved = qaLogRepository.save(InterviewQaLog.question(
                sessionId, nextStep, question.questionType(), question.questionText(), question.knowledgeId()));
        return QuestionResponse.from(saved);
    }

    /** @return 다음 문항 번호 */
    private int validateNextQuestion(InterviewSession session, List<InterviewQaLog> qaLogs, int maxQuestions) {
        if (!session.isInProgress()) {
            throw new BusinessException(ErrorCode.INVALID_SESSION_STATUS);
        }
        if (qaLogs.size() >= maxQuestions) {
            throw new BusinessException(ErrorCode.QUESTION_LIMIT_REACHED);
        }
        InterviewQaLog last = qaLogs.getLast();
        if (!last.isAnswered()) {
            throw new BusinessException(ErrorCode.PREVIOUS_ANSWER_REQUIRED);
        }
        return last.getStep() + 1;
    }
}
