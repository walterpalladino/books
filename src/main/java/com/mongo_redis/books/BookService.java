package com.mongo_redis.books;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;


@Service
public class BookService {

    public static final String SEARCH_CACHE = "books-search";
    private static final Logger log = LoggerFactory.getLogger(BookService.class);

    private final BookRepository repository;
    private final BookSearchQuery searchQuery;
    private final ApplicationEventPublisher events;

    public BookService(BookRepository repository, BookSearchQuery searchQuery, ApplicationEventPublisher events) {
        this.repository = repository;
        this.searchQuery = searchQuery;
        this.events = events;
    }

    @CacheEvict(cacheNames = SEARCH_CACHE, allEntries = true)
    public Book save(Book book) {
        Book saved = repository.save(book);
        events.publishEvent(new BooksChangedEvent());   // <- here
        return saved;
    }

    @Cacheable(cacheNames = SEARCH_CACHE, key = "#req.cacheKey()")
    public PageResponseDto<BookDto> search(SearchBooksRequestDto req) {
        log.debug("Spring Cache MISS: {}", req.cacheKey());
        return searchQuery.run(req);
    }

}
