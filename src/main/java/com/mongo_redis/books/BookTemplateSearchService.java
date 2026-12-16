package com.mongo_redis.books;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;

@Service
public class BookTemplateSearchService {

    private static final Logger log = LoggerFactory.getLogger(BookTemplateSearchService.class);
    private static final String PREFIX = "books-search-manual::";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final BookSearchQuery searchQuery;
    private final RedisTemplate<String, PageResponseDto<BookDto>> redisTemplate;

    public BookTemplateSearchService(BookSearchQuery searchQuery,
                                     RedisTemplate<String, PageResponseDto<BookDto>> redisTemplate) {
        this.searchQuery = searchQuery;
        this.redisTemplate = redisTemplate;
    }

    public PageResponseDto<BookDto> search(SearchBooksRequestDto req) {
        String key = PREFIX + req.cacheKey();

        try {
            PageResponseDto<BookDto> cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                log.debug("RedisTemplate HIT: {}", key);
                return cached;
            }
        } catch (RuntimeException e) {
            log.warn("Redis read failed, falling back to Mongo: {}", e.getMessage());
        }

        log.debug("RedisTemplate MISS: {}", key);
        PageResponseDto<BookDto> result = searchQuery.run(req);

        try {
            redisTemplate.opsForValue().set(key, result, TTL);
        } catch (RuntimeException e) {
            log.warn("Redis write failed, result not cached: {}", e.getMessage());
        }
        return result;
    }

    @EventListener
    public void onBooksChanged(BooksChangedEvent event) {
        ScanOptions options = ScanOptions.scanOptions().match(PREFIX + "*").count(500).build();
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            cursor.forEachRemaining(keys::add);
            if (!keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
            log.debug("Evicted {} manual search entries", keys.size());
        } catch (RuntimeException e) {
            log.warn("Redis eviction failed, entries will expire via TTL: {}", e.getMessage());
        }
    }
}
