package com.aiinterview.aiinterviewbackend.global.trace;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청마다 {@code X-Trace-Id}를 MDC({@code traceId})에 저장하고 응답 헤더로 돌려준다.
 *
 * <p>요청 헤더에 값이 있으면 이어받고, 없거나 형식이 올바르지 않으면 16자리 값을 새로 만든다.
 * Spring Security 필터보다 먼저 실행되어 인증 실패 응답·로그에도 traceId가 포함된다. (설계 문서 4-2)
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";

    /** 로그 위조(개행 삽입 등)를 막기 위해 허용하는 형식 */
    private static final Pattern VALID_TRACE_ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = resolveTraceId(request.getHeader(HEADER));
        MDC.put(MDC_KEY, traceId);
        response.setHeader(HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** HTTP 요청 밖(스케줄러 등)에서 traceId가 필요할 때도 같은 형식으로 만든다. */
    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /** 지금 처리 중인 요청의 traceId. 없으면 새로 만든다. */
    public static String currentTraceId() {
        String traceId = MDC.get(MDC_KEY);
        return traceId != null ? traceId : newTraceId();
    }

    private String resolveTraceId(String headerValue) {
        if (headerValue != null && VALID_TRACE_ID.matcher(headerValue).matches()) {
            return headerValue;
        }
        return newTraceId();
    }
}
