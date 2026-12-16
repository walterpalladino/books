package com.mongo_redis.books;

import java.io.Serializable;
import java.util.List;

@SuppressWarnings("serial") // List isn't Serializable as a type, but the runtime list from toList() is
public record PageResponseDto<T extends Serializable>(
        List<T> items,
        long total,
        int start,
        int limit,
        boolean hasMore
) implements Serializable {

    public static <T extends Serializable> PageResponseDto<T> of(List<T> items, long total, int start, int limit) {
        return new PageResponseDto<>(items, total, start, limit, start + items.size() < total);
    }
}