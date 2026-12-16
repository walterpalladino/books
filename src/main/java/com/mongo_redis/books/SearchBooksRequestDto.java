package com.mongo_redis.books;

import java.math.BigDecimal;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;


public record SearchBooksRequestDto(
        String title,          // contains, case-insensitive
        String author,         // contains, case-insensitive
        String isbn,           // exact match
        Integer yearFrom,
        Integer yearTo,
        @DecimalMin("0.00") BigDecimal priceMin,
        @DecimalMin("0.00") BigDecimal priceMax,
        @Min(0) Integer start,
        @Min(1) @Max(100) Integer limit,
        String sortBy,
        @Pattern(regexp = "(?i)asc|desc") String sortDir
) {
    public static final Set<String> SORTABLE =
            Set.of("title", "author", "publishedYear", "price", "createdAt");

    public SearchBooksRequestDto {
        start = start == null ? 0 : start;
        limit = limit == null ? 20 : limit;

        sortBy = (sortBy == null || sortBy.isBlank()) ? "title" : sortBy.strip();
        sortDir = (sortDir == null || sortDir.isBlank()) ? "asc" : sortDir.strip();
    }

    @JsonIgnore
    @AssertTrue(message = "yearTo must be greater than or equal to yearFrom")
    public boolean isYearRangeValid() {
        return yearFrom == null || yearTo == null || yearTo >= yearFrom;
    }

    @JsonIgnore
    @AssertTrue(message = "priceMax must be greater than or equal to priceMin")
    public boolean isPriceRangeValid() {
        return priceMin == null || priceMax == null || priceMax.compareTo(priceMin) >= 0;
    }

    @JsonIgnore
    @AssertTrue(message = "sortBy must be one of: title, author, publishedYear, price, createdAt")
    public boolean isSortByValid() {
        return SORTABLE.contains(sortBy);
    }



    public String cacheKey() {
        return String.join("|",
                "title=" + text(title, true),
                "author=" + text(author, true),
                "isbn=" + text(isbn, false),
                "yearFrom=" + val(yearFrom),
                "yearTo=" + val(yearTo),
                "priceMin=" + num(priceMin),
                "priceMax=" + num(priceMax),
                "start=" + start,
                "limit=" + limit,
                "sortBy=" + sortBy,
                "sortDir=" + sortDir.toLowerCase(Locale.ROOT));
    }

    private static String text(String s, boolean caseInsensitive) {
        if (s == null || s.isBlank()) return "~";                 // ~ never appears in URL-encoded output
        String v = s.strip();
        if (caseInsensitive) v = v.toLowerCase(Locale.ROOT);
        return URLEncoder.encode(v, StandardCharsets.UTF_8);      // escapes | = , and spaces
    }

    private static String val(Object o) {
        return o == null ? "~" : o.toString();
    }

    private static String num(BigDecimal d) {
        return d == null ? "~" : d.stripTrailingZeros().toPlainString();
    }

}