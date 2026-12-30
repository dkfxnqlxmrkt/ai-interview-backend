package com.aiinterview.aiinterviewbackend.interview.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aiinterview.aiinterviewbackend.support.Contracts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** {@code user.withdrawn} 본문의 형식 확인. 계약 스키마와 같은 것을 형식 오류로 보는지 확인한다. */
class UserWithdrawnMessageTest {

    static final String EXAMPLE = Contracts.read("events/examples/user.withdrawn.json");

    final UserWithdrawnConsumer consumer =
            new UserWithdrawnConsumer(null, JsonMapper.builder().build());

    @Test
    void 계약_예시에서_회원_번호를_읽는다() {
        assertThat(consumer.withdrawnUserId(EXAMPLE)).isEqualTo(42);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "\"eventId\"|\"id\"",
                "880e8400-e29b-41d4-a716-446655440003|1-1-1-1-1",
                "\"9f8e7d6c5b4a3210\"|\"\"",
                "\"9f8e7d6c5b4a3210\"|null",
                "USER_WITHDRAWN|REPORT_GENERATED",
                "15:00:00.000+09:00|15:00:00",
                "15:00:00.000+09:00|15:00+09:00",
                "2026-12-28|2026-13-28",
                "\"payload\"|\"data\"",
                "\"userId\"|\"memberId\"",
                "42|\"42\"",
                "42|42.5",
                "42|0",
                "42|null",
            })
    void 필수_값이_없거나_형식이_다르면_형식_오류다(String from, String to) {
        String message = EXAMPLE.replace(from, to);
        assertThat(Contracts.validate(Contracts.USER_WITHDRAWN, message)).isNotEmpty();

        assertThatThrownBy(() -> consumer.withdrawnUserId(message)).isInstanceOf(InvalidEventException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "null", "[]", "42", "{\"eventId\": ", "not json"})
    void JSON_객체가_아니면_형식_오류다(String message) {
        // Spring Kafka가 맨 안쪽 원인으로 재시도 여부를 정하므로 원인이 붙으면 안 된다.
        assertThatThrownBy(() -> consumer.withdrawnUserId(message))
                .isInstanceOf(InvalidEventException.class)
                .hasNoCause();
    }
}
