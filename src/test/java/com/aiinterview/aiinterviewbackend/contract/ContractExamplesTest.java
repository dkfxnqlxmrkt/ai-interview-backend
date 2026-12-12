package com.aiinterview.aiinterviewbackend.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.support.Contracts;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 계약 폴더의 예시가 자기 스키마에 맞는지(예시가 낡지 않게), 스키마마다 예시가 있는지, 검증기가 실제로 위반을 잡는지 확인한다.
 *
 * <p>예시 경로 규칙: {@code <영역>/examples/<경로>/<이름>[--<분기>].json} → 스키마 {@code <영역>/<경로>/<이름>.schema.json}
 */
class ContractExamplesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static Stream<String> examples() throws Exception {
        try (Stream<Path> files = Files.walk(root())) {
            return files
                    .filter(Files::isRegularFile)
                    .map(ContractExamplesTest::relative)
                    .filter(path -> path.contains("/examples/") && path.endsWith(".json"))
                    .sorted()
                    .toList()
                    .stream();
        }
    }

    @ParameterizedTest
    @MethodSource("examples")
    void 예시는_자기_스키마에_맞는다(String example) {
        Contracts.assertValid(schemaOf(example), Contracts.read(example));
    }

    @Test
    void 모든_스키마에_예시가_하나_이상_있다() throws Exception {
        Set<String> covered = examples().map(ContractExamplesTest::schemaOf).collect(Collectors.toSet());
        List<String> schemas;
        try (Stream<Path> files = Files.walk(root())) {
            schemas = files.map(ContractExamplesTest::relative)
                    .filter(path -> path.endsWith(".schema.json"))
                    .toList();
        }
        assertThat(schemas).hasSizeGreaterThanOrEqualTo(20);
        assertThat(covered).containsAll(schemas);
    }

    // ---------- 음성 확인: 검증기가 실제로 동작한다 ----------

    @Test
    void 필수_필드가_빠지면_위반이다() {
        ObjectNode event = example("events/examples/answer.submitted.json");
        ((ObjectNode) event.get("payload")).remove("qaLogId");

        assertThat(Contracts.validate(Contracts.ANSWER_SUBMITTED, event.toString()))
                .anySatisfy(error -> assertThat(error).contains("qaLogId"));
    }

    @Test
    void 필드_타입이_다르면_위반이다() {
        ObjectNode response = example("rest/examples/interviews/create-session.response.json");
        response.put("sessionId", "1024");

        assertThat(Contracts.validate(Contracts.REST_CREATE_SESSION, response.toString()))
                .isNotEmpty();
    }

    @Test
    void 계약에_없는_필드가_있으면_위반이다() {
        ObjectNode response = example("ai-worker/examples/questions-first.response.json");
        response.put("score", 90);

        assertThat(Contracts.validate(Contracts.AI_FIRST_RESPONSE, response.toString()))
                .isNotEmpty();
    }

    @Test
    void 허용되지_않은_enum_값은_위반이다() {
        ObjectNode request = example("ai-worker/examples/questions-first.request.json");
        request.put("occupation", "DEV");

        assertThat(Contracts.validate(Contracts.AI_FIRST_REQUEST, request.toString()))
                .isNotEmpty();
    }

    @Test
    void occurredAt에_오프셋이_없으면_위반이다() {
        ObjectNode event = example("events/examples/interview.completed.json");
        event.put("occurredAt", "2026-12-03T11:40:00");

        assertThat(Contracts.validate(Contracts.INTERVIEW_COMPLETED, event.toString()))
                .isNotEmpty();
    }

    @Test
    void report_generated가_FAILED인데_reportId가_있으면_위반이다() {
        ObjectNode event = example("events/examples/report.generated--failed.json");
        ((ObjectNode) event.get("payload")).put("reportId", 305);

        assertThat(Contracts.validate(Contracts.REPORT_GENERATED, event.toString()))
                .isNotEmpty();
    }

    @Test
    void report_generated가_COMPLETED인데_reportId가_null이면_위반이다() {
        ObjectNode event = example("events/examples/report.generated--completed.json");
        ((ObjectNode) event.get("payload")).putNull("reportId");

        assertThat(Contracts.validate(Contracts.REPORT_GENERATED, event.toString()))
                .isNotEmpty();
    }

    @Test
    void eventId가_UUID가_아니면_위반이다() {
        ObjectNode event = example("events/examples/answer.submitted.json");
        event.put("eventId", "not-a-uuid");

        assertThat(Contracts.validate(Contracts.ANSWER_SUBMITTED, event.toString()))
                .isNotEmpty();
    }

    @Test
    void 오류_응답의_fieldErrors_항목은_message를_쓴다() {
        ObjectNode error = example("rest/examples/common/error.response--invalid-input.json");
        ObjectNode fieldError = (ObjectNode) error.get("fieldErrors").get(0);
        fieldError.set("reason", fieldError.remove("message"));

        assertThat(Contracts.validate(Contracts.REST_ERROR, error.toString())).isNotEmpty();
    }

    // ---------- helpers ----------

    /** {@code events/examples/report.generated--failed.json} → {@code events/report.generated.schema.json} */
    static String schemaOf(String example) {
        int examplesIndex = example.indexOf("/examples/");
        String area = example.substring(0, examplesIndex);
        String rest = example.substring(examplesIndex + "/examples/".length());
        String name = rest.substring(0, rest.length() - ".json".length());
        int variant = name.indexOf("--");
        if (variant >= 0) {
            name = name.substring(0, variant);
        }
        return area + "/" + name + ".schema.json";
    }

    private static ObjectNode example(String path) {
        JsonNode node = JSON.readTree(Contracts.read(path));
        return (ObjectNode) node;
    }

    private static Path root() throws URISyntaxException {
        URL url = ContractExamplesTest.class.getClassLoader().getResource(Contracts.ROOT);
        assertThat(url).as("계약 폴더 %s", Contracts.ROOT).isNotNull();
        return Paths.get(url.toURI());
    }

    private static String relative(Path path) {
        try {
            return root().relativize(path).toString().replace('\\', '/');
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
