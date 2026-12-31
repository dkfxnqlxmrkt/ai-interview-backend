package com.aiinterview.aiinterviewbackend.interview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 면접 세션. 상태 전이 규칙은 설계 문서 3-3의 4-2·4-3을 따른다.
 *
 * <p>{@code COMPLETED}·{@code completed_at}은 옛 방식의 AI Worker나 {@code AnalysisResultService}가 SQL로 기록하므로 읽기 전용으로
 * 매핑한다. 상태 변경은 세션 행을 잠근 뒤에 하므로 그 사이 AI Worker가 같은 행을 바꾸지 못한다. {@link DynamicUpdate}로 바뀐 컬럼만 갱신한다.
 */
@Entity
@DynamicUpdate
@Table(name = "interview_sessions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InterviewSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idx")
    private Long id;

    @Column(name = "user_idx", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50, updatable = false)
    private Occupation occupation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private Experience experience;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SessionStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    /** 리포트를 저장할 때 SQL로 기록한다. */
    @Column(name = "completed_at", insertable = false, updatable = false)
    private LocalDateTime completedAt;

    private InterviewSession(Long userId, Occupation occupation, Experience experience) {
        this.userId = userId;
        this.occupation = occupation;
        this.experience = experience;
        this.status = SessionStatus.IN_PROGRESS;
        this.createdAt = LocalDateTime.now();
    }

    public static InterviewSession start(Long userId, Occupation occupation, Experience experience) {
        return new InterviewSession(userId, occupation, experience);
    }

    /** {@code now} 시점의 상태. 이어하기 제한이 지난 {@code IN_PROGRESS}는 {@code ABANDONED}다. */
    public SessionStatus statusAt(LocalDateTime now, Duration resumeLimit) {
        return status.at(now, createdAt, resumeLimit);
    }

    /** {@code IN_PROGRESS} 또는 {@code FAILED}에서 분석을 (다시) 요청한다. {@code finished_at}을 {@code now}로 기록한다. */
    public void startAnalysis(LocalDateTime now) {
        if (status != SessionStatus.IN_PROGRESS && status != SessionStatus.FAILED) {
            throw new IllegalStateException("분석을 요청할 수 없는 상태입니다: " + status);
        }
        this.status = SessionStatus.ANALYZING;
        this.finishedAt = now;
    }

    /** {@code IN_PROGRESS}에서 분석 없이 끝낸다. {@code finished_at}을 {@code now}로 기록한다. */
    public void finishWithoutAnswer(LocalDateTime now) {
        if (status != SessionStatus.IN_PROGRESS) {
            throw new IllegalStateException("답변 없이 종료할 수 없는 상태입니다: " + status);
        }
        this.status = SessionStatus.NO_ANSWER;
        this.finishedAt = now;
    }

    /**
     * {@code ANALYZING}에서 분석 요청 재발행을 시도한다. {@code finished_at}부터 {@code interval}이 지났으면 {@code finished_at}을
     * {@code now}로 갱신하고 {@code true}를 반환한다. 갱신하지 않으면 간격이 지난 뒤 호출할 때마다 재발행되기 때문이다.
     */
    public boolean renewAnalysisRequest(LocalDateTime now, Duration interval) {
        if (status != SessionStatus.ANALYZING
                || finishedAt == null
                || finishedAt.plus(interval).isAfter(now)) {
            return false;
        }
        this.finishedAt = now;
        return true;
    }
}
