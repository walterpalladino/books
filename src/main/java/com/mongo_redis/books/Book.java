package com.mongo_redis.books;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;

@Document(collection = "books")
public record Book(
        @Id String id,
        String title,
        String author,
        @Indexed(unique = true) String isbn,
        Integer publishedYear,
        @Field(targetType = FieldType.DECIMAL128) BigDecimal price,
        @CreatedDate Instant createdAt,
        @LastModifiedDate Instant updatedAt
) implements Serializable {

    public Book withId(String id) {
        return new Book(id, title, author, isbn, publishedYear, price, createdAt, updatedAt);
    }
}