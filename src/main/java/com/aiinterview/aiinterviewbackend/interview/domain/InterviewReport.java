package com.aiinterview.aiinterviewbackend.interview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 면접 종합 리포트. AI Worker가 {@code interview.completed}를 처리하며 생성하고, Core API는 조회만 한다 (설계 문서 3-3의 4-1).
 *
 * <p>세션당 하나({@code session_idx} UNIQUE)이며, 행이 있으면 리포트가 준비된 것으로 본다. 점수·범주별 점수·강점·약점은 DB 제약(V5)으로
 * null일 수 없다.
 */
@Entity
@Immutable
@Table(name = "interview_reports")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InterviewReport {

    @Id
    @Column(name = "idx")
    private Long id;

    @Column(name = "session_idx", nullable = false)
    private Long sessionId;

    @Column(name = "total_score", nullable = false, precision = 5, scale = 2)
    private BigDecimal totalScore;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "category_scores", nullable = false)
    private CategoryScores categoryScores;

    @Column(name = "overall_feedback", nullable = false)
    private String overallFeedback;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "strengths", nullable = false)
    private List<String> strengths;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "weaknesses", nullable = false)
    private List<String> weaknesses;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
