package com.aiinterview.aiinterviewbackend.global.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;

/**
 * 설계 문서(4-2) 표준 JSON 로그 포맷으로 stdout에 한 줄씩 출력한다.
 *
 * <pre>
 * {"timestamp":"2026-12-03T12:15:00.123+09:00","level":"INFO","service":"ai-interview-backend",
 *  "logger":"...","thread":"...","traceId":"9f8e7d6c5b4a3210","message":"..."}
 * </pre>
 *
 * <p>MDC 값(traceId, sessionId 등)은 모두 최상위 필드로 출력되고, 예외가 있으면 {@code stackTrace}가 추가된다.
 */
public class JsonLogFormatter implements StructuredLogFormatter<ILoggingEvent> {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");

    private final JsonWriter<ILoggingEvent> writer;

    public JsonLogFormatter(Environment environment) {
        String service = environment.getProperty("spring.application.name", "ai-interview-backend");
        ZoneId zone = ZoneId.systemDefault();
        this.writer = JsonWriter.<ILoggingEvent>of(members -> {
                    members.add(
                            "timestamp", event -> TIMESTAMP.format(ZonedDateTime.ofInstant(event.getInstant(), zone)));
                    members.add("level", event -> event.getLevel().toString());
                    members.add("service", service);
                    members.add("logger", ILoggingEvent::getLoggerName);
                    members.add("thread", ILoggingEvent::getThreadName);
                    members.addMapEntries(ILoggingEvent::getMDCPropertyMap);
                    members.add("message", ILoggingEvent::getFormattedMessage);
                    members.add("stackTrace", ILoggingEvent::getThrowableProxy)
                            .whenNotNull()
                            .as(JsonLogFormatter::stackTrace);
                })
                .withNewLineAtEnd();
    }

    @Override
    public String format(ILoggingEvent event) {
        return writer.writeToString(event);
    }

    private static String stackTrace(IThrowableProxy proxy) {
        return ThrowableProxyUtil.asString(proxy);
    }
}
