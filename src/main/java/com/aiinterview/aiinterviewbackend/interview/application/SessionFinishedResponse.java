package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;

/** 면접 종료(분석 요청) 응답. 정상 처리되면 {@code status}는 항상 {@code ANALYZING}이다. */
public record SessionFinishedResponse(Long sessionId, SessionStatus status) {

    static SessionFinishedResponse from(InterviewSession session) {
        return new SessionFinishedResponse(session.getId(), session.getStatus());
    }
}
