package com.aiinterview.aiinterviewbackend.interview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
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

    @Column(name = "completed_at")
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

    public boolean isInProgress() {
        return status == SessionStatus.IN_PROGRESS;
    }
}
