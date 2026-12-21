package com.aiinterview.aiinterviewbackend.interview.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InterviewQaLogRepository extends JpaRepository<InterviewQaLog, Long> {

    List<InterviewQaLog> findBySessionIdOrderByStepAsc(Long sessionId);

    /** 세션에 속한 문항만 조회한다. 다른 세션의 문항 ID는 없는 것으로 취급한다. */
    Optional<InterviewQaLog> findByIdAndSessionId(Long id, Long sessionId);

    /**
     * 같은 사용자·직군·경력의 세션에서 나온 본질문. 세션 상태는 가리지 않는다. 원문이 같으면 하나만 남기고, 마지막으로 나온 시각이 최근인 순서로 정렬한다.
     *
     * @param excludedSessionId 결과에서 뺄 현재 세션. 없으면 null
     */
    @Query("""
            SELECT q.questionText
              FROM InterviewQaLog q
              JOIN InterviewSession s ON s.id = q.sessionId
             WHERE s.userId = :userId AND s.occupation = :occupation AND s.experience = :experience
               AND (:excludedSessionId IS NULL OR s.id <> :excludedSessionId)
               AND q.questionType = com.aiinterview.aiinterviewbackend.interview.domain.QuestionType.MAIN
             GROUP BY q.questionText
             ORDER BY MAX(q.createdAt) DESC, MAX(q.id) DESC
            """)
    List<String> findPreviousMainQuestions(
            Long userId, Occupation occupation, Experience experience, Long excludedSessionId);

    /**
     * 아직 답변하지 않은 문항에만 답변을 기록한다({@code answer_text IS NULL} 조건부 갱신).
     *
     * <p>엔티티 더티 체킹을 쓰지 않으므로 AI Worker가 쓰는 {@code analysis_status} 등 다른 컬럼은 건드리지 않는다.
     *
     * @return 갱신된 행 수. 0이면 이미 답변한 문항이다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE InterviewQaLog q
               SET q.answerText = :answerText, q.answerWordCount = :answerWordCount, q.answerTimeSec = :answerTimeSec
             WHERE q.id = :id AND q.answerText IS NULL
            """)
    int submitAnswer(Long id, String answerText, int answerWordCount, int answerTimeSec);

    /**
     * 세션 문항이 근거로 삼은 모범 답안 요약. 근거({@code knowledge_idx})가 없거나 지식 데이터가 재적재돼 사라진 문항은 결과에 없다.
     *
     * <p>{@code interview_knowledge}는 벡터 컬럼이 있어 엔티티로 매핑하지 않고 네이티브 쿼리로 읽는다.
     */
    @Query(value = """
                    SELECT q.idx AS qaLogId, k.answer_summary AS answerSummary
                      FROM interview_qa_logs q
                      JOIN interview_knowledge k ON k.idx = q.knowledge_idx
                     WHERE q.session_idx = :sessionId
                    """, nativeQuery = true)
    List<IdealAnswerSummary> findIdealAnswerSummaries(Long sessionId);

    /** 답변한 문항 수. 종료 후에는 분석 대상({@code SKIPPED} 제외) 문항 수와 같다. */
    int countBySessionIdAndAnswerTextIsNotNull(Long sessionId);

    /**
     * 단어 수가 {@code wordCount}보다 많은 답변이 있는지. 0을 넘기면 내용이 있는 답변이 있는지 확인한다. 빈 문자열이나 공백(탭·개행 포함)만 있는 답변은 {@link
     * InterviewQaLog#countWords}가 0으로 저장한다.
     */
    boolean existsBySessionIdAndAnswerWordCountGreaterThan(Long sessionId, int wordCount);

    /** 면접 종료 시 미답변 문항을 분석 대상에서 뺀다. */
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE InterviewQaLog q
               SET q.analysisStatus = com.aiinterview.aiinterviewbackend.interview.domain.AnalysisStatus.SKIPPED
             WHERE q.sessionId = :sessionId AND q.answerText IS NULL
            """)
    int skipUnanswered(Long sessionId);
}
