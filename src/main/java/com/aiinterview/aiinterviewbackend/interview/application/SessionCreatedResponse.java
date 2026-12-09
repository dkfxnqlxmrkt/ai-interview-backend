package com.aiinterview.aiinterviewbackend.interview.application;

import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;

/**
 * 세션 생성 응답.
 *
 * @param maxQuestions 세션당 최대 문항 수. 프론트엔드는 이 값으로 진행 표시와 종료 시점을 정한다.
 */
public record SessionCreatedResponse(
        Long sessionId,
        SessionStatus status,
        Occupation occupation,
        Experience experience,
        int maxQuestions,
        QuestionResponse question) {

    static SessionCreatedResponse of(InterviewSession session, InterviewQaLog firstQuestion, int maxQuestions) {
        return new SessionCreatedResponse(
                session.getId(),
                session.getStatus(),
                session.getOccupation(),
                session.getExperience(),
                maxQuestions,
                QuestionResponse.from(firstQuestion));
    }
}
