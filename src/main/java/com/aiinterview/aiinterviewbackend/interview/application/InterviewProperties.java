package com.aiinterview.aiinterviewbackend.interview.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 면접 진행 설정 ({@code app.interview}).
 *
 * @param maxQuestions 세션당 최대 문항 수. 세션 생성 응답의 {@code maxQuestions}로 내려가며, 요청 시점의 값을 적용한다.
 */
@ConfigurationProperties("app.interview")
public record InterviewProperties(int maxQuestions) {

    public InterviewProperties {
        if (maxQuestions < 1) {
            throw new IllegalArgumentException("app.interview.max-questions는 1 이상이어야 합니다.");
        }
    }
}
