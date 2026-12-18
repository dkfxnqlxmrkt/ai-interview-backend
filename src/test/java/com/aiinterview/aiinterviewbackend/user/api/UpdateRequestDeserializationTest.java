package com.aiinterview.aiinterviewbackend.user.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiinterview.aiinterviewbackend.user.api.UserController.UpdateRequest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 세터 경로로 필드 없음·null·값 세 상태가 구분되는지 고정한다. (JSON Merge Patch, AIS-66) */
class UpdateRequestDeserializationTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void 필드가_없으면_null이다() {
        assertThat(read("{}").phoneNumber()).isNull();
    }

    @Test
    void null을_보내면_빈_Optional이다() {
        assertThat(read("{\"phoneNumber\": null}").phoneNumber()).isEmpty();
    }

    @Test
    void 값을_보내면_그_값이다() {
        assertThat(read("{\"phoneNumber\": \"010-1234-5678\"}").phoneNumber()).isEqualTo(Optional.of("010-1234-5678"));
    }

    private UpdateRequest read(String json) {
        return jsonMapper.readValue(json, UpdateRequest.class);
    }
}
