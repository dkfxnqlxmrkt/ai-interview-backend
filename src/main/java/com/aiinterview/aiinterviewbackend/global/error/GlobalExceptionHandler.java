package com.aiinterview.aiinterviewbackend.global.error;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException e, HttpServletRequest request) {
        ErrorCode errorCode = e.getErrorCode();
        log.info("Business exception: {}", errorCode);
        ErrorResponse body = ErrorResponse.of(errorCode, request.getRequestURI());
        if (e instanceof RetryAfterException retryAfter) {
            return ResponseEntity.status(body.status())
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter.getRetryAfterSeconds()))
                    .body(body);
        }
        return toResponse(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(
            MethodArgumentNotValidException e, HttpServletRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = e.getBindingResult().getFieldErrors().stream()
                .map(error -> new ErrorResponse.FieldError(error.getField(), error.getDefaultMessage()))
                .toList();
        return toResponse(ErrorResponse.of(
                ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.getMessage(), request.getRequestURI(), fieldErrors));
    }

    /** 쿼리 파라미터·경로 변수 등 메서드 파라미터의 제약 조건(@Min, @Max 등) 위반 */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleMethodValidation(
            HandlerMethodValidationException e, HttpServletRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new ErrorResponse.FieldError(
                                result.getMethodParameter().getParameterName(), error.getDefaultMessage())))
                .toList();
        return toResponse(ErrorResponse.of(
                ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.getMessage(), request.getRequestURI(), fieldErrors));
    }

    /** 쿼리 파라미터·경로 변수 타입 변환 실패 (예: {@code ?page=abc}) */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(HttpServletRequest request) {
        return toResponse(ErrorResponse.of(ErrorCode.INVALID_INPUT, request.getRequestURI()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleNotReadable(HttpServletRequest request) {
        return toResponse(ErrorResponse.of(ErrorCode.INVALID_INPUT, request.getRequestURI()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpServletRequest request) {
        return toResponse(ErrorResponse.of(ErrorCode.METHOD_NOT_ALLOWED, request.getRequestURI()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(HttpServletRequest request) {
        return toResponse(ErrorResponse.of(ErrorCode.NOT_FOUND, request.getRequestURI()));
    }

    /** 메서드 보안(@PreAuthorize 등)에서 발생한 예외는 Security 핸들러와 같은 응답으로 맞춘다. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(HttpServletRequest request) {
        return toResponse(ErrorResponse.of(ErrorCode.FORBIDDEN, request.getRequestURI()));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(HttpServletRequest request) {
        return toResponse(ErrorResponse.of(ErrorCode.UNAUTHORIZED, request.getRequestURI()));
    }

    /**
     * 클라이언트가 이미 연결을 끊은 응답(SSE 탭 닫기 등)에 쓰려다 난 오류. 응답을 쓸 수 없으므로 아무것도 하지 않는다. 이미 시작한
     * {@code text/event-stream} 응답에 JSON 에러를 쓰려 하지 않도록 {@link #handleUnexpected}보다 먼저 잡는다.
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleAsyncRequestNotUsable(AsyncRequestNotUsableException e) {
        log.debug("Client disconnected: {}", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception e, HttpServletRequest request) {
        log.error("Unexpected exception", e);
        return toResponse(ErrorResponse.of(ErrorCode.INTERNAL_ERROR, request.getRequestURI()));
    }

    private ResponseEntity<ErrorResponse> toResponse(ErrorResponse body) {
        return ResponseEntity.status(body.status()).body(body);
    }
}
