package com.mongo_redis.books;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;


public record CreateBookRequestDto(
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 120) String author,
        @NotBlank @Pattern(regexp = "^(97[89])?\\d{9}[\\dX]$",
                message = "must be a valid ISBN-10 or ISBN-13 (digits only, no hyphens)")
        String isbn,
        @Min(1450) @Max(2100) Integer publishedYear,
        @DecimalMin(value = "0.00") @Digits(integer = 8, fraction = 2) BigDecimal price
) {

    public Book toEntity() {
        return new Book(null, title.strip(), author.strip(), isbn, publishedYear, price, null, null);
    }
}