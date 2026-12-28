package com.aiinterview.aiinterviewbackend.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 레포 간 계약(JSON Schema, {@code src/test/resources/contracts/})으로 JSON 문서를 검증한다. 구조와 규칙은 계약 폴더의 {@code README.md}.
 *
 * <p>경로는 계약 폴더 기준 상대 경로다(예: {@code events/answer.submitted.schema.json}). {@code format}(uuid·date-time)도 검사한다.
 */
public final class Contracts {

    public static final String ROOT = "contracts/";

    // 이벤트·API
    public static final String ANSWER_SUBMITTED = "events/answer.submitted.schema.json";
    public static final String INTERVIEW_COMPLETED = "events/interview.completed.schema.json";
    public static final String REPORT_GENERATED = "events/report.generated.schema.json";
    public static final String USER_WITHDRAWN = "events/user.withdrawn.schema.json";
    public static final String AI_FIRST_REQUEST = "ai-worker/questions-first.request.schema.json";
    public static final String AI_FIRST_RESPONSE = "ai-worker/questions-first.response.schema.json";
    public static final String AI_NEXT_REQUEST = "ai-worker/questions-next.request.schema.json";
    public static final String AI_NEXT_RESPONSE = "ai-worker/questions-next.response.schema.json";

    // REST·SSE
    public static final String REST_TOKEN = "rest/auth/token.response.schema.json";
    public static final String REST_SIGNUP = "rest/auth/signup.response.schema.json";
    public static final String REST_LOGIN_ID_RECOVERY = "rest/auth/login-id-recovery.response.schema.json";
    public static final String REST_ME = "rest/users/me.response.schema.json";
    public static final String REST_CREATE_SESSION = "rest/interviews/create-session.response.schema.json";
    public static final String REST_NEXT_QUESTION = "rest/interviews/next-question.response.schema.json";
    public static final String REST_FINISH = "rest/interviews/finish.response.schema.json";
    public static final String REST_LIST_SESSIONS = "rest/interviews/list-sessions.response.schema.json";
    public static final String REST_GET_SESSION = "rest/interviews/get-session.response.schema.json";
    public static final String REST_GET_REPORT = "rest/interviews/get-report.response.schema.json";
    public static final String REST_ERROR = "rest/common/error.response.schema.json";
    public static final String SSE_CONNECTED = "rest/notifications/sse-connected.data.schema.json";
    public static final String SSE_REPORT_READY = "rest/notifications/sse-report-ready.data.schema.json";
    public static final String SSE_REPORT_FAILED = "rest/notifications/sse-report-failed.data.schema.json";

    // 내부 REST
    public static final String INTERNAL_USER_CONTACT = "internal/users/contact.response.schema.json";

    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(
            SpecificationVersion.DRAFT_2020_12,
            builder -> builder.schemaRegistryConfig(
                    SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));
    private static final Map<String, Schema> SCHEMAS = new ConcurrentHashMap<>();

    private Contracts() {}

    /** 위반 목록(위치와 메시지). 맞으면 빈 목록 */
    public static List<String> validate(String schemaPath, String json) {
        return schema(schemaPath).validate(json, InputFormat.JSON).stream()
                .map(error -> error.getInstanceLocation() + ": " + error.getMessage())
                .toList();
    }

    /** 문서가 계약에 맞지 않으면 위반 목록과 함께 실패한다. */
    public static void assertValid(String schemaPath, String json) {
        assertThat(validate(schemaPath, json))
                .as("계약 %s 위반. 문서: %s", schemaPath, json)
                .isEmpty();
    }

    /** 계약 폴더의 파일(예시 등)을 읽는다. */
    public static String read(String path) {
        try (InputStream in = Contracts.class.getClassLoader().getResourceAsStream(ROOT + path)) {
            if (in == null) {
                throw new IllegalArgumentException("계약 파일이 없습니다: " + ROOT + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Schema schema(String schemaPath) {
        return SCHEMAS.computeIfAbsent(schemaPath, path -> {
            Schema schema = REGISTRY.getSchema(SchemaLocation.of("classpath:" + ROOT + path));
            schema.initializeValidators();
            return schema;
        });
    }
}
