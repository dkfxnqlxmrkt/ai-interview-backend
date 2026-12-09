package com.aiinterview.aiinterviewbackend.interview.api;

import com.aiinterview.aiinterviewbackend.interview.application.InterviewService;
import com.aiinterview.aiinterviewbackend.interview.application.QuestionResponse;
import com.aiinterview.aiinterviewbackend.interview.application.SessionCreatedResponse;
import com.aiinterview.aiinterviewbackend.interview.application.SessionFinishedResponse;
import com.aiinterview.aiinterviewbackend.interview.domain.Experience;
import com.aiinterview.aiinterviewbackend.interview.domain.Occupation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 면접 세션 생성·질문 출제·답변 제출·종료 API (설계 문서 3-2의 2장). */
@RestController
@RequestMapping("/api/v1/interviews/sessions")
@RequiredArgsConstructor
public class InterviewController {

    private final InterviewService interviewService;

    /** 세션을 만들고 첫 질문을 반환한다. */
    @PostMapping
    public ResponseEntity<SessionCreatedResponse> createSession(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateSessionRequest request) {
        SessionCreatedResponse response =
                interviewService.createSession(userId(jwt), request.occupation(), request.experience());
        return ResponseEntity.created(URI.create("/api/v1/interviews/sessions/" + response.sessionId()))
                .body(response);
    }

    /** 이전 문답을 바탕으로 다음 질문(본질문 또는 꼬리질문)을 출제한다. */
    @PostMapping("/{sessionId}/questions/next")
    public QuestionResponse nextQuestion(@AuthenticationPrincipal Jwt jwt, @PathVariable Long sessionId) {
        return interviewService.nextQuestion(userId(jwt), sessionId);
    }

    /** 답변을 저장하고 비동기 채점을 요청한다. 채점 결과를 기다리지 않으므로 본문 없이 202를 반환한다. */
    @PostMapping("/{sessionId}/answers")
    public ResponseEntity<Void> submitAnswer(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long sessionId,
            @Valid @RequestBody SubmitAnswerRequest request) {
        interviewService.submitAnswer(
                userId(jwt), sessionId, request.qaLogId(), request.answerText(), request.answerTimeSec());
        return ResponseEntity.accepted().build();
    }

    /** 면접을 종료하고 종합 리포트 생성을 요청한다. 분석은 비동기로 진행되므로 202를 반환한다. */
    @PostMapping("/{sessionId}/finish")
    public ResponseEntity<SessionFinishedResponse> finish(
            @AuthenticationPrincipal Jwt jwt, @PathVariable Long sessionId) {
        return ResponseEntity.accepted().body(interviewService.finish(userId(jwt), sessionId));
    }

    private Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }

    /** {@code occupation}에 허용되지 않은 값이 오면 역직렬화 단계에서 400 INVALID_INPUT */
    public record CreateSessionRequest(
            @NotNull Occupation occupation, @NotNull Experience experience) {}

    /**
     * @param answerText 빈 문자열은 무응답으로 허용한다.
     * @param answerTimeSec 답변에 걸린 시간(초)
     */
    public record SubmitAnswerRequest(
            @NotNull Long qaLogId,
            @NotNull @Size(max = 5000) String answerText,
            @NotNull @Min(0) @Max(120) Integer answerTimeSec) {}
}
