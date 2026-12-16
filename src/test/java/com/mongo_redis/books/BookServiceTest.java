package com.mongo_redis.books;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@ExtendWith(MockitoExtension.class)
class BookServiceTest {

    @Mock
    private BookRepository repository;

    @Mock
    private BookSearchQuery searchQuery;

    @Mock
    private ApplicationEventPublisher events;

    @InjectMocks
    private BookService bookService;

    // ---------- helpers ----------

    private static Book book(String id, String title) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new Book(id, title, "Author " + id, "isbn-" + id, 2020,
                new BigDecimal("19.99"), now, now);
    }

    private static SearchBooksRequestDto search(String title, Integer start, Integer limit) {
        return new SearchBooksRequestDto(title, null, null, null, null, null, null,
                start, limit, null, null);
    }

    private static PageResponseDto<BookDto> page(Book... books) {
        List<BookDto> items = java.util.Arrays.stream(books).map(BookDto::from).toList();
        return PageResponseDto.of(items, items.size(), 0, 20);
    }

    // ---------- save (plain unit tests) ----------

    @Test
    void save_persistsAndReturnsSavedBook() {
        Book toSave = book(null, "Dune");
        Book saved = toSave.withId("42");
        when(repository.save(toSave)).thenReturn(saved);

        Book result = bookService.save(toSave);

        assertThat(result).isSameAs(saved);
        verify(repository).save(toSave);
    }

    @Test
    void save_publishesBooksChangedEventAfterPersisting() {
        Book toSave = book(null, "Dune");
        when(repository.save(toSave)).thenReturn(toSave.withId("42"));

        bookService.save(toSave);

        InOrder order = inOrder(repository, events);
        order.verify(repository).save(toSave);
        order.verify(events).publishEvent(new BooksChangedEvent());
        order.verifyNoMoreInteractions();
    }

    @Test
    void save_whenRepositoryFails_doesNotPublishEvent() {
        Book toSave = book(null, "Dune");
        when(repository.save(toSave)).thenThrow(new IllegalStateException("duplicate isbn"));

        assertThatThrownBy(() -> bookService.save(toSave))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("duplicate isbn");

        verifyNoInteractions(events);
    }

    @Test
    void save_doesNotTouchSearchQuery() {
        Book toSave = book(null, "Dune");
        when(repository.save(toSave)).thenReturn(toSave);

        bookService.save(toSave);

        verifyNoInteractions(searchQuery);
    }

    // ---------- search (plain unit tests) ----------

    @Test
    void search_delegatesToSearchQuery() {
        SearchBooksRequestDto req = search("dune", 0, 10);
        PageResponseDto<BookDto> expected = page(book("1", "Dune"));
        when(searchQuery.run(req)).thenReturn(expected);

        PageResponseDto<BookDto> result = bookService.search(req);

        assertThat(result).isSameAs(expected);
        verify(searchQuery).run(req);
        verifyNoInteractions(repository, events);
    }

    @Test
    void search_propagatesQueryExceptions() {
        SearchBooksRequestDto req = search("dune", 0, 10);
        when(searchQuery.run(req)).thenThrow(new IllegalArgumentException("bad sort"));

        assertThatThrownBy(() -> bookService.search(req))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("bad sort");
    }

    // ---------- caching behaviour (Spring proxy, in-memory cache) ----------

    /**
     * Verifies the @Cacheable / @CacheEvict wiring through a real Spring proxy,
     * using an in-memory cache manager instead of Redis.
     */
    @Nested
    @SpringJUnitConfig(CachingTests.Config.class)
    class CachingTests {

        @Configuration
        @EnableCaching
        static class Config {
            @Bean
            CacheManager cacheManager() {
                return new ConcurrentMapCacheManager(BookService.SEARCH_CACHE);
            }

            @Bean
            BookRepository bookRepository() {
                return mock(BookRepository.class);
            }

            @Bean
            BookSearchQuery bookSearchQuery() {
                return mock(BookSearchQuery.class);
            }

            @Bean
            ApplicationEventPublisher applicationEventPublisher() {
                return mock(ApplicationEventPublisher.class);
            }

            @Bean
            BookService bookService(BookRepository repository, BookSearchQuery searchQuery,
                                    ApplicationEventPublisher events) {
                return new BookService(repository, searchQuery, events);
            }
        }

        @Autowired
        private BookService service;

        @Autowired
        private BookRepository mockRepository;

        @Autowired
        private BookSearchQuery mockSearchQuery;

        @Autowired
        private CacheManager cacheManager;

        @BeforeEach
        void resetState() {
            reset(mockRepository, mockSearchQuery);
            cacheManager.getCache(BookService.SEARCH_CACHE).clear();
        }

        @Test
        void search_sameRequest_hitsCacheOnSecondCall() {
            SearchBooksRequestDto req = search("dune", 0, 10);
            PageResponseDto<BookDto> expected = page(book("1", "Dune"));
            when(mockSearchQuery.run(any())).thenReturn(expected);

            PageResponseDto<BookDto> first = service.search(req);
            PageResponseDto<BookDto> second = service.search(req);

            assertThat(first).isEqualTo(expected);
            assertThat(second).isEqualTo(expected);
            verify(mockSearchQuery, times(1)).run(any());
        }

        @Test
        void search_equivalentRequests_shareCacheKey() {
            // cacheKey() lower-cases and strips title, so these are the same search
            when(mockSearchQuery.run(any())).thenReturn(page(book("1", "Dune")));

            service.search(search("Dune", 0, 10));
            service.search(search("  dune  ", 0, 10));

            verify(mockSearchQuery, times(1)).run(any());
        }

        @Test
        void search_differentRequests_areCachedSeparately() {
            when(mockSearchQuery.run(any())).thenReturn(page(book("1", "Dune")));

            service.search(search("dune", 0, 10));
            service.search(search("dune", 10, 10));
            service.search(search("foundation", 0, 10));

            verify(mockSearchQuery, times(3)).run(any());
        }

        @Test
        void search_storesResultUnderRequestCacheKey() {
            SearchBooksRequestDto req = search("dune", 0, 10);
            PageResponseDto<BookDto> expected = page(book("1", "Dune"));
            when(mockSearchQuery.run(any())).thenReturn(expected);

            service.search(req);

            assertThat(cacheManager.getCache(BookService.SEARCH_CACHE).get(req.cacheKey()))
                    .isNotNull()
                    .extracting(w -> w.get())
                    .isEqualTo(expected);
        }

        @Test
        void save_evictsAllSearchEntries() {
            when(mockSearchQuery.run(any())).thenReturn(page(book("1", "Dune")));
            Book toSave = book(null, "Dune Messiah");
            when(mockRepository.save(toSave)).thenReturn(toSave.withId("2"));

            SearchBooksRequestDto a = search("dune", 0, 10);
            SearchBooksRequestDto b = search("foundation", 0, 10);
            service.search(a);
            service.search(b);

            service.save(toSave);

            service.search(a);
            service.search(b);
            verify(mockSearchQuery, times(4)).run(any());
        }

        @Test
        void save_whenRepositoryFails_doesNotEvictCache() {
            // @CacheEvict defaults to afterInvocation; it is skipped when the method throws
            when(mockSearchQuery.run(any())).thenReturn(page(book("1", "Dune")));
            Book toSave = book(null, "Dune Messiah");
            when(mockRepository.save(toSave)).thenThrow(new IllegalStateException("boom"));

            SearchBooksRequestDto req = search("dune", 0, 10);
            service.search(req);

            assertThatThrownBy(() -> service.save(toSave)).isInstanceOf(IllegalStateException.class);

            service.search(req);
            verify(mockSearchQuery, times(1)).run(any());
        }
    }
}
