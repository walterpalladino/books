package com.mongo_redis.books;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/**
 * Sample using Redis template
 */
@Component
public class BookSearchQuery {

    private final MongoTemplate mongoTemplate;

    public BookSearchQuery(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public PageResponseDto<BookDto> run(SearchBooksRequestDto req) {
        List<Criteria> filters = new ArrayList<>();

        if (hasText(req.title()))
            filters.add(Criteria.where("title").regex(contains(req.title())));
        if (hasText(req.author()))
            filters.add(Criteria.where("author").regex(contains(req.author())));
        if (hasText(req.isbn()))
            filters.add(Criteria.where("isbn").is(req.isbn().strip()));

        if (req.yearFrom() != null || req.yearTo() != null) {
            Criteria c = Criteria.where("publishedYear");
            if (req.yearFrom() != null) c = c.gte(req.yearFrom());
            if (req.yearTo() != null) c = c.lte(req.yearTo());
            filters.add(c);
        }
        if (req.priceMin() != null || req.priceMax() != null) {
            Criteria c = Criteria.where("price");
            if (req.priceMin() != null) c = c.gte(req.priceMin());
            if (req.priceMax() != null) c = c.lte(req.priceMax());
            filters.add(c);
        }

        Query query = filters.isEmpty()
                ? new Query()
                : new Query(new Criteria().andOperator(filters));

        long total = mongoTemplate.count(query, Book.class);

        Sort.Direction dir = Sort.Direction.fromString(req.sortDir());
        query.with(Sort.by(dir, req.sortBy()).and(Sort.by("_id")))
                .skip(req.start())
                .limit(req.limit());

        List<BookDto> books = mongoTemplate.find(query, Book.class)
                .stream().map(BookDto::from).toList();

        return PageResponseDto.of(books, total, req.start(), req.limit());
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static Pattern contains(String s) {
        return Pattern.compile(Pattern.quote(s.strip()), Pattern.CASE_INSENSITIVE);
    }

}
