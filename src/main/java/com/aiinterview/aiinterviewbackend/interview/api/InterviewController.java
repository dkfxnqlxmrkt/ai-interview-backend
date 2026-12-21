package com.aiinterview.aiinterviewbackend.interview.api;

import com.aiinterview.aiinterviewbackend.global.api.PageResponse;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewQueryService;
import com.aiinterview.aiinterviewbackend.interview.application.InterviewService;
import com.aiinterview.aiinterviewbackend.interview.application.QuestionResponse;
import com.aiinterview.aiinterviewbackend.interview.application.ReportResponse;
import com.aiinterview.aiinterviewbackend.interview.application.SessionCreatedResponse;
import com.aiinterview.aiinterviewbackend.interview.application.SessionDetailResponse;
import com.aiinterview.aiinterviewbackend.interview.application.SessionFinishedResponse;
import com.aiinterview.aiinterviewbackend.interview.application.SessionSummaryResponse;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 면접 세션 생성·진행·종료와 이력·리포트 조회 API (설계 문서 3-2의 2장). */
@RestController
@RequestMapping("/api/v1/interviews/sessions")
@RequiredArgsConstructor
public class InterviewController {

    private final InterviewService interviewService;
    private final InterviewQueryService queryService;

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

    /** 면접을 종료하고 종합 리포트 생성을 요청한다. 분석은 비동기로 진행되므로 202를 반환한다. 내용이 있는 답변이 없으면 분석 없이 끝낸다. */
    @PostMapping("/{sessionId}/finish")
    public ResponseEntity<SessionFinishedResponse> finish(
            @AuthenticationPrincipal Jwt jwt, @PathVariable Long sessionId) {
        return ResponseEntity.accepted().body(interviewService.finish(userId(jwt), sessionId));
    }

    /** 내 면접 이력. 생성일 내림차순. */
    @GetMapping
    public PageResponse<SessionSummaryResponse> getSessions(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) @Max(PageResponse.MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PageResponse.MAX_PAGE_SIZE) int size) {
        return queryService.getSessions(userId(jwt), page, size);
    }

    /** 세션 상태와 문항 상세. {@code COMPLETED} 전에는 문항별 점수·피드백이 null이다. */
    @GetMapping("/{sessionId}")
    public SessionDetailResponse getSession(@AuthenticationPrincipal Jwt jwt, @PathVariable Long sessionId) {
        return queryService.getSession(userId(jwt), sessionId);
    }

    /** 종합 코칭 리포트. 아직 생성되지 않았으면 409 REPORT_NOT_READY. */
    @GetMapping("/{sessionId}/report")
    public ReportResponse getReport(@AuthenticationPrincipal Jwt jwt, @PathVariable Long sessionId) {
        return queryService.getReport(userId(jwt), sessionId);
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
