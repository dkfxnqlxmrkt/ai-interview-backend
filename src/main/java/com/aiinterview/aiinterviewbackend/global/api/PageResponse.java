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

    /** 페이지 크기({@code size}) 상한 */
    public static final int MAX_PAGE_SIZE = 100;

    /** 페이지 번호({@code page}) 상한. 넘으면 offset({@code page * size})이 int 범위를 벗어나 JPA가 쿼리를 만들지 못한다. */
    public static final int MAX_PAGE = Integer.MAX_VALUE / MAX_PAGE_SIZE - 1;

    public static <E, T> PageResponse<T> of(Page<E> page, Function<? super E, ? extends T> mapper) {
        return new PageResponse<>(
                page.getContent().stream().<T>map(mapper).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
