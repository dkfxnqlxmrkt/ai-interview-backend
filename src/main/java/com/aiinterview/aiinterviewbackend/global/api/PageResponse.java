package com.aiinterview.aiinterviewbackend.global.api;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/**
 * 페이징 응답 공통 형식. Spring Data {@link Page}를 그대로 직렬화하지 않고 필요한 값만 고정된 형태로 노출한다.
 *
 * @param page 0부터 시작하는 페이지 번호
 */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public static <E, T> PageResponse<T> of(Page<E> page, Function<? super E, ? extends T> mapper) {
        return new PageResponse<>(
                page.getContent().stream().<T>map(mapper).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
