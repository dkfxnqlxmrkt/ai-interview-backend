package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;

/** 면접 종료 응답. {@code status}는 분석을 요청했으면 {@code ANALYZING}, 내용이 있는 답변이 없으면 {@code NO_ANSWER}다. */
public record SessionFinishedResponse(Long sessionId, SessionStatus status) {

    static SessionFinishedResponse from(InterviewSession session) {
        return new SessionFinishedResponse(session.getId(), session.getStatus());
    }
}
