package com.mongo_redis.books;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * End-to-end tests for {@link BooksController}: real HTTP server, real MongoDB and real Redis
 * (both started in Docker by Testcontainers, see {@link TestcontainersConfiguration}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class BooksControllerIntegrationTest {

    private static final ParameterizedTypeReference<PageResponseDto<BookDto>> PAGE =
            new ParameterizedTypeReference<>() {};

    private static final String SPRING_CACHE_PREFIX = BookService.SEARCH_CACHE + "::";
    private static final String MANUAL_CACHE_PREFIX = "books-search-manual::";

    @Autowired
    private RestTestClient client;

    @Autowired
    private BookRepository repository;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void cleanState() {
        repository.deleteAll();
        redisTemplate.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
    }

    // ---------- helpers ----------

    private static Map<String, Object> bookJson(String title, String author, String isbn,
                                                Integer year, String price) {
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
        body.put("author", author);
        body.put("isbn", isbn);
        body.put("publishedYear", year);
        body.put("price", price == null ? null : new BigDecimal(price));
        return body;
    }

    private BookDto create(String title, String author, String isbn, int year, String price) {
        return client.post().uri("/api/books")
                .contentType(MediaType.APPLICATION_JSON)
                .body(bookJson(title, author, isbn, year, price))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(BookDto.class)
                .returnResult().getResponseBody();
    }

    private void seedCatalog() {
        create("Dune", "Frank Herbert", "9780441013593", 1965, "9.99");
        create("Dune Messiah", "Frank Herbert", "9780593098233", 1969, "18.00");
        create("Children of Dune", "Frank Herbert", "9780593098240", 1976, "18.00");
        create("Foundation", "Isaac Asimov", "9780553293357", 1951, "7.99");
        create("I, Robot", "Isaac Asimov", "9780553382563", 1950, "15.50");
    }

    private PageResponseDto<BookDto> search(String path, Map<String, Object> request) {
        return client.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus().isOk()
                .expectBody(PAGE)
                .returnResult().getResponseBody();
    }

    private static List<String> titles(PageResponseDto<BookDto> page) {
        return page.items().stream().map(BookDto::title).toList();
    }

    // ---------- POST /api/books ----------

    @Nested
    class Create {

        @Test
        void validBook_returns201WithLocationAndPersistsIt() {
            BookDto created = client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("  Dune  ", " Frank Herbert ", "9780441013593", 1965, "9.99"))
                    .exchange()
                    .expectStatus().isCreated()
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                    .expectBody(BookDto.class)
                    .returnResult().getResponseBody();

            assertThat(created).isNotNull();
            assertThat(created.id()).isNotBlank();
            assertThat(created.title()).isEqualTo("Dune");          // stripped
            assertThat(created.author()).isEqualTo("Frank Herbert"); // stripped
            assertThat(created.isbn()).isEqualTo("9780441013593");
            assertThat(created.publishedYear()).isEqualTo(1965);
            assertThat(created.price()).isEqualByComparingTo("9.99");
            assertThat(created.createdAt()).isNotNull();             // Mongo auditing
            assertThat(created.updatedAt()).isNotNull();

            Book stored = repository.findById(created.id()).orElseThrow();
            assertThat(stored.title()).isEqualTo("Dune");
            assertThat(stored.price()).isEqualByComparingTo("9.99"); // Decimal128 round-trip
        }

        @Test
        void validBook_locationHeaderPointsToNewId() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune", "Frank Herbert", "9780441013593", 1965, "9.99"))
                    .exchange()
                    .expectStatus().isCreated()
                    .expectHeader().value("Location", location -> {
                        String id = location.substring(location.lastIndexOf('/') + 1);
                        assertThat(location).endsWith("/api/books/" + id);
                        assertThat(repository.findById(id)).isPresent();
                    });
        }

        @Test
        void optionalFieldsMayBeOmitted() {
            BookDto created = client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune", "Frank Herbert", "0441013597", null, null)) // ISBN-10
                    .exchange()
                    .expectStatus().isCreated()
                    .expectBody(BookDto.class)
                    .returnResult().getResponseBody();

            assertThat(created.publishedYear()).isNull();
            assertThat(created.price()).isNull();
        }

        @Test
        void duplicateIsbn_returns409ProblemDetail() {
            create("Dune", "Frank Herbert", "9780441013593", 1965, "9.99");

            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune (reprint)", "Frank Herbert", "9780441013593", 2005, "12.00"))
                    .exchange()
                    .expectStatus().isEqualTo(409)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody()
                    .jsonPath("$.status").isEqualTo(409)
                    .jsonPath("$.title").isEqualTo("Duplicate ISBN")
                    .jsonPath("$.detail").isEqualTo("A book with this ISBN already exists");

            assertThat(repository.count()).isEqualTo(1);
        }

        @Test
        void missingRequiredFields_returns400() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("publishedYear", 2000))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(repository.count()).isZero();
        }

        @Test
        void hyphenatedIsbn_returns400() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune", "Frank Herbert", "978-0441013593", 1965, "9.99"))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(repository.count()).isZero();
        }

        @Test
        void outOfRangeYear_returns400() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune", "Frank Herbert", "9780441013593", 1200, "9.99"))
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        @Test
        void negativePrice_returns400() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune", "Frank Herbert", "9780441013593", 1965, "-1.00"))
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        @Test
        void tooManyPriceDecimals_returns400() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune", "Frank Herbert", "9780441013593", 1965, "9.999"))
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        @Test
        void malformedJson_returns400() {
            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{ not json")
                    .exchange()
                    .expectStatus().isBadRequest();
        }
    }

    // ---------- POST /api/books/search and /api/books/search/manual (shared behaviour) ----------

    /** Query semantics that both search endpoints must honour against real MongoDB. */
    abstract class SearchContract {

        abstract String path();

        @BeforeEach
        void seed() {
            seedCatalog();
        }

        @Test
        void emptyRequest_returnsAllSortedByTitleWithDefaults() {
            PageResponseDto<BookDto> page = search(path(), Map.of());

            assertThat(titles(page)).containsExactly(
                    "Children of Dune", "Dune", "Dune Messiah", "Foundation", "I, Robot");
            assertThat(page.total()).isEqualTo(5);
            assertThat(page.start()).isZero();
            assertThat(page.limit()).isEqualTo(20);
            assertThat(page.hasMore()).isFalse();
        }

        @Test
        void titleFilter_isCaseInsensitiveContains() {
            PageResponseDto<BookDto> page = search(path(), Map.of("title", "  DUNE "));

            assertThat(titles(page)).containsExactly("Children of Dune", "Dune", "Dune Messiah");
            assertThat(page.total()).isEqualTo(3);
        }

        @Test
        void titleFilter_treatsRegexCharactersLiterally() {
            assertThat(search(path(), Map.of("title", "I, Robot")).items()).hasSize(1);
            assertThat(search(path(), Map.of("title", ".*")).items()).isEmpty();
        }

        @Test
        void authorFilter_isCaseInsensitiveContains() {
            PageResponseDto<BookDto> page = search(path(), Map.of("author", "asimov"));

            assertThat(titles(page)).containsExactly("Foundation", "I, Robot");
        }

        @Test
        void isbnFilter_isExactMatch() {
            assertThat(titles(search(path(), Map.of("isbn", "9780553293357"))))
                    .containsExactly("Foundation");
            assertThat(search(path(), Map.of("isbn", "978055329335")).items()).isEmpty();
        }

        @Test
        void yearRange_isInclusive() {
            PageResponseDto<BookDto> page = search(path(),
                    Map.of("yearFrom", 1951, "yearTo", 1969, "sortBy", "publishedYear"));

            assertThat(titles(page)).containsExactly("Foundation", "Dune", "Dune Messiah");
        }

        @Test
        void priceRange_isInclusiveAndComparesDecimalsNumerically() {
            PageResponseDto<BookDto> page = search(path(),
                    Map.of("priceMin", new BigDecimal("9.99"), "priceMax", new BigDecimal("15.5"),
                            "sortBy", "price"));

            assertThat(titles(page)).containsExactly("Dune", "I, Robot");
        }

        @Test
        void combinedFilters_areAnded() {
            PageResponseDto<BookDto> page = search(path(),
                    Map.of("author", "herbert", "priceMin", new BigDecimal("10")));

            assertThat(titles(page)).containsExactly("Children of Dune", "Dune Messiah");
        }

        @Test
        void sortDescending_withIdTieBreakerKeepsOrderStable() {
            PageResponseDto<BookDto> page = search(path(),
                    Map.of("sortBy", "price", "sortDir", "DESC"));

            assertThat(page.items()).extracting(BookDto::price)
                    .usingElementComparator(BigDecimal::compareTo)
                    .containsExactly(new BigDecimal("18.00"), new BigDecimal("18.00"),
                            new BigDecimal("15.50"), new BigDecimal("9.99"), new BigDecimal("7.99"));
            // equal prices are ordered by _id, i.e. insertion order
            assertThat(titles(page).subList(0, 2)).containsExactly("Dune Messiah", "Children of Dune");
        }

        @Test
        void paging_returnsRequestedSliceAndHasMore() {
            PageResponseDto<BookDto> first = search(path(), Map.of("start", 0, "limit", 2));
            PageResponseDto<BookDto> middle = search(path(), Map.of("start", 2, "limit", 2));
            PageResponseDto<BookDto> last = search(path(), Map.of("start", 4, "limit", 2));

            assertThat(titles(first)).containsExactly("Children of Dune", "Dune");
            assertThat(first.hasMore()).isTrue();
            assertThat(titles(middle)).containsExactly("Dune Messiah", "Foundation");
            assertThat(middle.hasMore()).isTrue();
            assertThat(titles(last)).containsExactly("I, Robot");
            assertThat(last.hasMore()).isFalse();
            assertThat(List.of(first.total(), middle.total(), last.total())).containsOnly(5L);
        }

        @Test
        void startBeyondTotal_returnsEmptyPage() {
            PageResponseDto<BookDto> page = search(path(), Map.of("start", 50));

            assertThat(page.items()).isEmpty();
            assertThat(page.total()).isEqualTo(5);
            assertThat(page.hasMore()).isFalse();
        }

        @Test
        void noMatches_returnsEmptyPage() {
            PageResponseDto<BookDto> page = search(path(), Map.of("title", "Neuromancer"));

            assertThat(page.items()).isEmpty();
            assertThat(page.total()).isZero();
        }

        @Test
        void invalidRequests_return400() {
            List<Map<String, Object>> invalid = List.of(
                    Map.of("sortBy", "isbn"),
                    Map.of("sortDir", "sideways"),
                    Map.of("limit", 0),
                    Map.of("limit", 101),
                    Map.of("start", -1),
                    Map.of("priceMin", -1),
                    Map.of("yearFrom", 2000, "yearTo", 1990),
                    Map.of("priceMin", 20, "priceMax", 10));

            for (Map<String, Object> request : invalid) {
                client.post().uri(path())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .exchange()
                        .expectStatus().isBadRequest();
            }
        }
    }

    @Nested
    class SpringCacheSearch extends SearchContract {

        @Override
        String path() {
            return "/api/books/search";
        }
    }

    @Nested
    class ManualRedisSearch extends SearchContract {

        @Override
        String path() {
            return "/api/books/search/manual";
        }
    }

    // ---------- Redis caching behaviour ----------

    @Nested
    class Caching {

        private final Map<String, Object> herbertQuery = Map.of("author", "herbert");
        private final SearchBooksRequestDto herbertDto =
                new SearchBooksRequestDto(null, "herbert", null, null, null, null, null,
                        null, null, null, null);

        @BeforeEach
        void seed() {
            seedCatalog();
        }

        /** Inserts straight into Mongo, bypassing BookService and therefore any cache eviction. */
        private void insertBehindTheCachesBack() {
            repository.save(new Book(null, "God Emperor of Dune", "Frank Herbert",
                    "9780593098257", 1981, new BigDecimal("18.00"), null, null));
        }

        @Test
        void springCache_storesResultInRedisAndServesItOnRepeat() {
            PageResponseDto<BookDto> first = search("/api/books/search", herbertQuery);
            assertThat(redisTemplate.hasKey(SPRING_CACHE_PREFIX + herbertDto.cacheKey())).isTrue();

            insertBehindTheCachesBack();
            PageResponseDto<BookDto> second = search("/api/books/search", herbertQuery);

            assertThat(second).isEqualTo(first);
            assertThat(second.total()).isEqualTo(3); // stale on purpose: served from Redis
        }

        @Test
        void springCache_equivalentRequestsShareAnEntry() {
            search("/api/books/search", Map.of("author", "herbert"));
            insertBehindTheCachesBack();

            PageResponseDto<BookDto> page = search("/api/books/search",
                    Map.of("author", "  HERBERT ", "sortDir", "ASC"));

            assertThat(page.total()).isEqualTo(3);
        }

        @Test
        void manualCache_storesResultInRedisAndServesItOnRepeat() {
            PageResponseDto<BookDto> first = search("/api/books/search/manual", herbertQuery);
            String key = MANUAL_CACHE_PREFIX + herbertDto.cacheKey();
            assertThat(redisTemplate.hasKey(key)).isTrue();
            assertThat(redisTemplate.getExpire(key)).isBetween(1L, 600L);

            insertBehindTheCachesBack();
            PageResponseDto<BookDto> second = search("/api/books/search/manual", herbertQuery);

            assertThat(second).isEqualTo(first);
            assertThat(second.total()).isEqualTo(3);
        }

        @Test
        void endpointsUseIndependentCaches() {
            search("/api/books/search", herbertQuery);
            insertBehindTheCachesBack();

            assertThat(search("/api/books/search", herbertQuery).total()).isEqualTo(3);
            assertThat(search("/api/books/search/manual", herbertQuery).total()).isEqualTo(4);
        }

        @Test
        void creatingABook_evictsBothCaches() {
            search("/api/books/search", herbertQuery);
            search("/api/books/search/manual", herbertQuery);
            search("/api/books/search/manual", Map.of("title", "foundation"));
            assertThat(redisTemplate.keys(MANUAL_CACHE_PREFIX + "*")).hasSize(2);

            create("God Emperor of Dune", "Frank Herbert", "9780593098257", 1981, "18.00");

            assertThat(redisTemplate.keys(SPRING_CACHE_PREFIX + "*")).isEmpty();
            assertThat(redisTemplate.keys(MANUAL_CACHE_PREFIX + "*")).isEmpty();
            assertThat(search("/api/books/search", herbertQuery).total()).isEqualTo(4);
            assertThat(search("/api/books/search/manual", herbertQuery).total()).isEqualTo(4);
        }

        @Test
        void failedCreate_doesNotEvictCaches() {
            search("/api/books/search", herbertQuery);
            search("/api/books/search/manual", herbertQuery);

            client.post().uri("/api/books")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(bookJson("Dune again", "Frank Herbert", "9780441013593", 1965, "9.99"))
                    .exchange()
                    .expectStatus().isEqualTo(409);

            assertThat(redisTemplate.hasKey(SPRING_CACHE_PREFIX + herbertDto.cacheKey())).isTrue();
            assertThat(redisTemplate.keys(MANUAL_CACHE_PREFIX + "*")).hasSize(1);
        }

        @Test
        void invalidSearch_isNotCached() {
            client.post().uri("/api/books/search")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("sortBy", "isbn"))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(redisTemplate.keys("*")).isEmpty();
        }
    }
}
