package com.aiinterview.aiinterviewbackend.interview.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 면접 진행 설정 ({@code app.interview}).
 *
 * @param maxQuestions 세션당 최대 문항 수. 세션 생성 응답의 {@code maxQuestions}로 내려가며, 요청 시점의 값을 적용한다.
 * @param reanalysisInterval {@code ANALYZING} 세션에 {@code finish}를 다시 호출했을 때 {@code interview.completed}를 재발행하기까지
 *     기다리는 시간. {@code finished_at}부터 잰다 (설계 문서 3-3의 4-3). 분석 타임아웃보다 짧아야 의미가 있다.
 */
@ConfigurationProperties("app.interview")
public record InterviewProperties(int maxQuestions, Duration reanalysisInterval) {

    public InterviewProperties {
        if (maxQuestions < 1) {
            throw new IllegalArgumentException("app.interview.max-questions는 1 이상이어야 합니다.");
        }
        if (reanalysisInterval == null || reanalysisInterval.isNegative()) {
            throw new IllegalArgumentException("app.interview.reanalysis-interval은 0 이상이어야 합니다.");
        }
    }
}
