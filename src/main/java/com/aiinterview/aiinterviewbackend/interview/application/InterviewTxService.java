package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.GeneratedQuestion;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.NextQuestionRequest;
import com.aiinterview.aiinterviewbackend.aiworker.AiWorkerApi.QaHistoryItem;
import com.aiinterview.aiinterviewbackend.global.error.BusinessException;
import com.aiinterview.aiinterviewbackend.global.error.ErrorCode;
import com.aiinterview.aiinterviewbackend.interview.domain.AnswerSubmittedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewCompletedEvent;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLogRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSessionRepository;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 면접 진행의 DB 트랜잭션 구간. AI Worker 호출을 트랜잭션 밖에 두기 위해 {@link InterviewService}와 나눴다.
 *
 * <p>다음 질문은 읽기 트랜잭션에서 검증한 뒤 AI Worker를 호출하고, 저장 트랜잭션에서 세션 행을 잠근 채 다시 검증한다.
 * 같은 세션에 요청이 동시에 와도 문항은 하나만 추가된다.
 *
 * <p>도메인 이벤트는 이 클래스의 트랜잭션 안에서 발행한다. 트랜잭션 밖에서 발행하면 AFTER_COMMIT 리스너가 실행되지 않는다 (설계 문서 3-3의 3장).
 */
@Service
@RequiredArgsConstructor
public class InterviewTxService {

    private final InterviewSessionRepository sessionRepository;
    private final InterviewQaLogRepository qaLogRepository;
    private final WithdrawnUserService withdrawnUserService;
    private final ApplicationEventPublisher eventPublisher;
    private final InterviewProperties properties;
    private final AnalysisRequester analysisRequester;

    @Transactional
    public SessionCreatedResponse createSession(
            Long userId, Occupation occupation, Experience experience, GeneratedQuestion question, int maxQuestions) {
        // 탈퇴한 뒤에도 Access Token은 만료까지 유효하고, AI Worker를 기다리는 동안 탈퇴할 수도 있다.
        withdrawnUserService.requireNotWithdrawn(userId);
        InterviewSession session = sessionRepository.save(InterviewSession.start(userId, occupation, experience));
        InterviewQaLog firstQuestion = qaLogRepository.save(InterviewQaLog.question(
                session.getId(),
                1,
                question.questionType(),
                question.questionText(),
                question.knowledgeId(),
                question.idealAnswerSummary()));
        return SessionCreatedResponse.of(session, firstQuestion, maxQuestions);
    }

    /** 새 면접의 첫 질문 요청에 담을 지난 본질문. 아직 세션이 없으므로 제외할 세션도 없다. */
    @Transactional(readOnly = true)
    public List<String> findPreviousQuestions(Long userId, Occupation occupation, Experience experience) {
        return qaLogRepository.findPreviousMainQuestions(userId, occupation, experience, null);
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
        List<String> previousQuestions = qaLogRepository.findPreviousMainQuestions(
                userId, session.getOccupation(), session.getExperience(), sessionId);
        return new NextQuestionRequest(
                sessionId,
                session.getOccupation(),
                session.getExperience(),
                nextStep,
                maxQuestions,
                history,
                previousQuestions);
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
                sessionId,
                nextStep,
                question.questionType(),
                question.questionText(),
                question.knowledgeId(),
                question.idealAnswerSummary()));
        if (properties.eventFlowEnabled()) {
            // 꼬리질문이 채점에 밀리지 않게 다음 질문이 나온 뒤에 이전 답변의 채점을 요청한다 (설계 문서 3-3의 7-3).
            analysisRequester.requestScoring(sessionId, qaLogs.getLast().getId(), now());
        }
        return QuestionResponse.from(saved);
    }

    /**
     * 답변을 저장하고 {@link AnswerSubmittedEvent}를 발행한다. 새 흐름({@link InterviewProperties#eventFlowEnabled()})이면 발행하지 않고,
     * 다음 질문을 저장하거나 면접을 끝낼 때 채점을 요청한다.
     *
     * <p>세션 행을 잠가 같은 세션의 종료·다음 질문 요청과 순서를 맞춘다. 검사 순서: 세션 소유 → 진행 중 → 문항 소속 → 미답변.
     */
    @Transactional
    public void submitAnswer(Long userId, Long sessionId, Long qaLogId, String answerText, int answerTimeSec) {
        InterviewSession session = sessionRepository
                .findByIdAndUserIdForUpdate(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
        requireInProgress(session);
        InterviewQaLog qaLog = qaLogRepository
                .findByIdAndSessionId(qaLogId, sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.QA_LOG_NOT_FOUND));
        int updated =
                qaLogRepository.submitAnswer(qaLogId, answerText, InterviewQaLog.countWords(answerText), answerTimeSec);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.ANSWER_ALREADY_SUBMITTED);
        }
        if (properties.eventFlowEnabled()) {
            return;
        }
        eventPublisher.publishEvent(new AnswerSubmittedEvent(
                sessionId,
                userId,
                qaLogId,
                qaLog.getStep(),
                session.getOccupation(),
                session.getExperience(),
                qaLog.getQuestionText(),
                answerText));
    }

    /**
     * 면접을 종료하고 종합 리포트 생성을 요청한다. 상태별 처리는 설계 문서 3-3의 4-3을 따른다. 아래의 "발행"은 {@code interview.completed}이고, 새
     * 흐름({@link InterviewProperties#eventFlowEnabled()})이면 그 대신 남은 채점과 리포트를 요청한다.
     *
     * <ul>
     *   <li>{@code IN_PROGRESS}: 미답변 문항을 {@code SKIPPED}로 바꾼다. 내용이 있는 답변이 있으면 {@code ANALYZING}으로 전환한 뒤 발행하고, 없으면
     *       {@code NO_ANSWER}로 끝내고 발행하지 않는다
     *   <li>{@code FAILED}: {@code ANALYZING}으로 전환하고 {@code finished_at}을 갱신한 뒤 재발행
     *   <li>{@code ANALYZING}: {@code finished_at}부터 {@code reanalysisInterval}이 지났을 때만 재발행 (상태는 그대로)
     *   <li>{@code COMPLETED}·{@code NO_ANSWER}·{@code ABANDONED}(이어하기 제한이 지난 {@code IN_PROGRESS}): 409
     * </ul>
     *
     * <p>세션 행을 잠가 같은 세션의 답변 제출과 순서를 맞춘다. AI Worker의 상태 변경도 이 잠금이 풀린 뒤에 반영된다.
     */
    @Transactional
    public SessionFinishedResponse finish(Long userId, Long sessionId, Duration reanalysisInterval) {
        InterviewSession session = sessionRepository
                .findByIdAndUserIdForUpdate(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
        LocalDateTime now = now();
        switch (session.statusAt(now, properties.resumeLimit())) {
            case IN_PROGRESS -> {
                qaLogRepository.skipUnanswered(sessionId);
                if (qaLogRepository.existsBySessionIdAndAnswerWordCountGreaterThan(sessionId, 0)) {
                    session.startAnalysis(now);
                    requestAnalysis(session, false);
                } else {
                    session.finishWithoutAnswer(now);
                }
            }
            case FAILED -> {
                session.startAnalysis(now);
                requestAnalysis(session, true);
            }
            case ANALYZING -> {
                if (session.renewAnalysisRequest(now, reanalysisInterval)) {
                    requestAnalysis(session, true);
                }
            }
            case COMPLETED, NO_ANSWER, ABANDONED -> throw new BusinessException(ErrorCode.INVALID_SESSION_STATUS);
        }
        return SessionFinishedResponse.from(session);
    }

    private void requestAnalysis(InterviewSession session, boolean reanalysis) {
        if (properties.eventFlowEnabled()) {
            analysisRequester.requestOnFinish(session.getId(), session.getFinishedAt(), reanalysis);
            return;
        }
        eventPublisher.publishEvent(new InterviewCompletedEvent(
                session.getId(),
                session.getUserId(),
                session.getOccupation(),
                session.getExperience(),
                qaLogRepository.countBySessionIdAndAnswerTextIsNotNull(session.getId())));
    }

    /** DB와 같은 정밀도(마이크로초)로 자른 지금 시각. 채점 요청이 면접 종료 전인지 비교하는 값이 저장하며 달라지지 않게 한다. */
    private static LocalDateTime now() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }

    /** 이어하기 제한이 지난 세션({@code ABANDONED})도 거절한다. */
    private void requireInProgress(InterviewSession session) {
        if (session.statusAt(LocalDateTime.now(), properties.resumeLimit()) != SessionStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.INVALID_SESSION_STATUS);
        }
    }

    /** @return 다음 문항 번호 */
    private int validateNextQuestion(InterviewSession session, List<InterviewQaLog> qaLogs, int maxQuestions) {
        requireInProgress(session);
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
