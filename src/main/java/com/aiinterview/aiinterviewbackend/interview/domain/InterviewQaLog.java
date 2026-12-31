package com.aiinterview.aiinterviewbackend.interview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 면접 문항(질문 1개와 그 답변). 질문을 출제할 때 행이 만들어지고 답변·분석 결과가 채워진다.
 *
 * <p>분석 필드(점수, 피드백, 감정·의도 등)는 옛 방식의 AI Worker나 {@code AnalysisResultService}가 조건부 SQL로 기록하므로, 엔티티에는 조회에
 * 필요한 컬럼만 읽기 전용으로 매핑한다. 쓰기 책임은 설계 문서 3-3의 4-1·7-4를 따른다.
 */
@Entity
@Table(name = "interview_qa_logs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InterviewQaLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @Column(name = "session_idx", nullable = false, updatable = false)
    private Long sessionId;

    @Column(nullable = false, updatable = false)
    private int step;

    @Enumerated(EnumType.STRING)
    @Column(name = "question_type", nullable = false, length = 20, updatable = false)
    private QuestionType questionType;

    @Column(name = "question_text", nullable = false, updatable = false)
    private String questionText;

    @Column(name = "question_word_count", nullable = false, updatable = false)
    private int questionWordCount;

    /** 질문의 근거가 된 {@code interview_knowledge.idx}. 근거가 없으면 null */
    @Column(name = "knowledge_idx", updatable = false)
    private Long knowledgeId;

    /** 출제할 때 AI Worker에서 받은 모범 답안 요약. 지식 데이터가 바뀌어도 고치지 않는다. 없으면 null */
    @Column(name = "ideal_answer_summary", updatable = false)
    private String idealAnswerSummary;

    /** null이면 미답변, 빈 문자열이면 무응답으로 제출 */
    @Column(name = "answer_text")
    private String answerText;

    @Column(name = "answer_word_count", nullable = false)
    private int answerWordCount;

    @Column(name = "answer_time_sec", nullable = false)
    private int answerTimeSec;

    /** 채점 후 SQL로 기록한다. 엔티티로는 읽기만 한다. */
    @Column(name = "score", precision = 5, scale = 2, insertable = false, updatable = false)
    private BigDecimal score;

    /** 채점 후 SQL로 기록한다. 엔티티로는 읽기만 한다. */
    @Column(name = "ai_feedback", insertable = false, updatable = false)
    private String aiFeedback;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_status", nullable = false, length = 20)
    private AnalysisStatus analysisStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private InterviewQaLog(
            Long sessionId,
            int step,
            QuestionType questionType,
            String questionText,
            Long knowledgeId,
            String idealAnswerSummary) {
        this.sessionId = sessionId;
        this.step = step;
        this.questionType = questionType;
        this.questionText = questionText;
        this.questionWordCount = countWords(questionText);
        this.knowledgeId = knowledgeId;
        this.idealAnswerSummary = idealAnswerSummary;
        this.analysisStatus = AnalysisStatus.PENDING;
        this.createdAt = LocalDateTime.now();
    }

    public static InterviewQaLog question(
            Long sessionId,
            int step,
            QuestionType questionType,
            String questionText,
            Long knowledgeId,
            String idealAnswerSummary) {
        return new InterviewQaLog(sessionId, step, questionType, questionText, knowledgeId, idealAnswerSummary);
    }

    public boolean isAnswered() {
        return answerText != null;
    }

    /** 출제 시각부터 잰 남은 답변 시간(초). 1초 미만은 올려서, 시간이 실제로 끝났을 때만 0이 된다. */
    public int answerRemainingSec(LocalDateTime now, Duration answerTimeLimit) {
        Duration remaining = Duration.between(now, createdAt.plus(answerTimeLimit));
        return Math.clamp(remaining.plusNanos(999_999_999).toSeconds(), 0, (int) answerTimeLimit.toSeconds());
    }

    /** 공백 기준 단어 수. 공백만 있거나 null이면 0 */
    public static int countWords(String text) {
        String trimmed = text == null ? "" : text.strip();
        return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
    }
}
