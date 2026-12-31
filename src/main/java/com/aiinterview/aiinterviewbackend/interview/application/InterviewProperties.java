package com.aiinterview.aiinterviewbackend.interview.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 면접 진행 설정 ({@code app.interview}).
 *
 * @param maxQuestions 세션당 최대 문항 수. 세션 생성·상세 응답의 {@code maxQuestions}로 내려가며, 요청 시점의 값을 적용한다.
 * @param resumeLimit 면접을 이어할 수 있는 시간. 세션 {@code created_at}부터 재며, 지나면 {@code ABANDONED}로 다룬다 (설계 문서 3-2의 2-1).
 * @param answerTimeLimit 문항별 답변 시간. 문항 {@code created_at}부터 재며, 남은 시간 표시에만 쓰고 지난 답변도 받는다 (설계 문서 3-2의 2-1).
 * @param reanalysisInterval {@code ANALYZING} 세션에 {@code finish}를 다시 호출했을 때 분석을 다시 요청하기까지
 *     기다리는 시간. {@code finished_at}부터 잰다 (설계 문서 3-3의 4-3). 분석 타임아웃보다 짧아야 의미가 있다.
 * @param analysisTimeout {@code ANALYZING} 세션을 {@code FAILED}로 바꾸기까지의 시간. {@code finished_at}부터 잰다 (설계 문서 3-3의 4-4)
 * @param analysisTimeoutCheckInterval 분석 타임아웃 세션을 찾는 주기
 * @param eventFlowEnabled 새 답변과 종료를 {@code scoring.requested}·{@code report.requested}로 보낼지 (설계 문서 3-3의 7장). 끄면 {@code
 *     answer.submitted}·{@code interview.completed}로 보낸다. 결과 수신과 아웃박스 발행은 이 값과 상관없이 돈다.
 */
@ConfigurationProperties("app.interview")
public record InterviewProperties(
        int maxQuestions,
        Duration resumeLimit,
        Duration answerTimeLimit,
        Duration reanalysisInterval,
        Duration analysisTimeout,
        Duration analysisTimeoutCheckInterval,
        boolean eventFlowEnabled) {

    public InterviewProperties {
        if (maxQuestions < 1) {
            throw new IllegalArgumentException("app.interview.max-questions는 1 이상이어야 합니다.");
        }
        if (resumeLimit == null || !resumeLimit.isPositive()) {
            throw new IllegalArgumentException("app.interview.resume-limit은 0보다 커야 합니다.");
        }
        if (answerTimeLimit == null || !answerTimeLimit.isPositive()) {
            throw new IllegalArgumentException("app.interview.answer-time-limit은 0보다 커야 합니다.");
        }
        if (reanalysisInterval == null || reanalysisInterval.isNegative()) {
            throw new IllegalArgumentException("app.interview.reanalysis-interval은 0 이상이어야 합니다.");
        }
        if (analysisTimeout == null || analysisTimeout.compareTo(reanalysisInterval) <= 0) {
            throw new IllegalArgumentException("app.interview.analysis-timeout은 reanalysis-interval보다 길어야 합니다.");
        }
        if (analysisTimeoutCheckInterval == null || !analysisTimeoutCheckInterval.isPositive()) {
            throw new IllegalArgumentException("app.interview.analysis-timeout-check-interval은 0보다 커야 합니다.");
        }
    }
}
