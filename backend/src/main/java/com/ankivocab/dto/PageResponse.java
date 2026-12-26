package com.ankivocab.dto;

import java.util.List;
import org.springframework.data.domain.Page;

/** One page of a longer list. Our own type, so the JSON does not depend on Spring's Page class. */
public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public static <T> PageResponse<T> of(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
