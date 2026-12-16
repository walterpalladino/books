package com.mongo_redis.books;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;


public record BookDto (
        String id,
        String title,
        String author,
        String isbn,
        Integer publishedYear,
        BigDecimal price,
        Instant createdAt,
        Instant updatedAt
) implements Serializable {

    public static BookDto from(Book book) {
        return new BookDto(
                book.id(),
                book.title(),
                book.author(),
                book.isbn(),
                book.publishedYear(),
                book.price(),
                book.createdAt(),
                book.updatedAt()
        );
    }
}
