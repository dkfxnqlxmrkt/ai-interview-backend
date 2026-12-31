package com.aiinterview.aiinterviewbackend.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewQaLog;
import com.aiinterview.aiinterviewbackend.interview.domain.InterviewSession;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import com.aiinterview.aiinterviewbackend.interview.domain.QuestionType;
import com.aiinterview.aiinterviewbackend.interview.domain.SessionStatus;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 이어하기 제한과 남은 답변 시간 계산의 경계값 (설계 문서 3-2의 2-1). */
class InterviewResumeTest {

    static final Duration RESUME_LIMIT = Duration.ofHours(24);

    @Test
    void 이어하기_제한에_정확히_도달한_시점부터_중단이다() {
        InterviewSession session = InterviewSession.start(1L, Occupation.ICT, Experience.NEW);
        LocalDateTime limit = session.getCreatedAt().plus(RESUME_LIMIT);

        assertThat(session.statusAt(limit.minusNanos(1), RESUME_LIMIT)).isEqualTo(SessionStatus.IN_PROGRESS);
        assertThat(session.statusAt(limit, RESUME_LIMIT)).isEqualTo(SessionStatus.ABANDONED);
        assertThat(session.getStatus()).isEqualTo(SessionStatus.IN_PROGRESS);
    }

    @Test
    void 종료한_세션은_제한이_지나도_상태가_그대로다() {
        InterviewSession session = InterviewSession.start(1L, Occupation.ICT, Experience.NEW);
        session.startAnalysis(session.getCreatedAt());

        assertThat(session.statusAt(session.getCreatedAt().plusDays(30), RESUME_LIMIT))
                .isEqualTo(SessionStatus.ANALYZING);
    }

    @ParameterizedTest
    @CsvSource({"-5000, 90", "0, 90", "1, 90", "43000, 47", "89999, 1", "90000, 0", "3600000, 0"})
    void 남은_답변_시간은_올림한_초이고_0과_제한_사이다(long elapsedMillis, int expected) {
        InterviewQaLog qaLog = InterviewQaLog.question(1L, 1, QuestionType.MAIN, "질문", null, null);
        LocalDateTime now = qaLog.getCreatedAt().plus(Duration.ofMillis(elapsedMillis));

        assertThat(qaLog.answerRemainingSec(now, Duration.ofSeconds(90))).isEqualTo(expected);
    }
}
