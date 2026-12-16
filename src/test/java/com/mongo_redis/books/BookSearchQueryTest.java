package com.mongo_redis.books;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

@ExtendWith(MockitoExtension.class)
class BookSearchQueryTest {

    @Mock
    private MongoTemplate mongoTemplate;

    @InjectMocks
    private BookSearchQuery bookSearchQuery;

    // ---------- helpers ----------

    private static SearchBooksRequestDto request(String title, String author, String isbn,
                                                 Integer yearFrom, Integer yearTo,
                                                 BigDecimal priceMin, BigDecimal priceMax,
                                                 Integer start, Integer limit,
                                                 String sortBy, String sortDir) {
        return new SearchBooksRequestDto(title, author, isbn, yearFrom, yearTo,
                priceMin, priceMax, start, limit, sortBy, sortDir);
    }

    private static SearchBooksRequestDto emptyRequest() {
        return request(null, null, null, null, null, null, null, null, null, null, null);
    }

    private static Book book(String id, String title) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new Book(id, title, "Author " + id, "isbn-" + id, 2020,
                new BigDecimal("19.99"), now, now);
    }

    /** Runs the query against stubbed mocks and returns the Query passed to find(). */
    private Query runAndCaptureFindQuery(SearchBooksRequestDto req) {
        when(mongoTemplate.count(any(Query.class), eq(Book.class))).thenReturn(0L);
        when(mongoTemplate.find(any(Query.class), eq(Book.class))).thenReturn(List.of());

        bookSearchQuery.run(req);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(captor.capture(), eq(Book.class));
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Document> andFilters(Query query) {
        Object and = query.getQueryObject().get("$and");
        assertThat(and).as("$and clause").isInstanceOf(List.class);
        return (List<Document>) and;
    }

    // ---------- tests ----------

    @Test
    void emptyRequest_usesEmptyFilterAndDefaultPaging() {
        Query query = runAndCaptureFindQuery(emptyRequest());

        assertThat(query.getQueryObject()).isEmpty();
        assertThat(query.getSkip()).isZero();
        assertThat(query.getLimit()).isEqualTo(20);
        assertThat(query.getSortObject())
                .isEqualTo(new Document("title", 1).append("_id", 1));
    }

    @Test
    void blankTextFilters_areIgnored() {
        Query query = runAndCaptureFindQuery(
                request("  ", "", "   ", null, null, null, null, null, null, null, null));

        assertThat(query.getQueryObject()).isEmpty();
    }

    @Test
    void titleAndAuthor_useQuotedCaseInsensitiveRegex() {
        Query query = runAndCaptureFindQuery(
                request("  Dune (1965)  ", " herbert ", null, null, null, null, null,
                        null, null, null, null));

        List<Document> filters = andFilters(query);
        assertThat(filters).hasSize(2);

        Pattern title = (Pattern) filters.get(0).get("title");
        assertThat(title.pattern()).isEqualTo(Pattern.quote("Dune (1965)"));
        assertThat(title.flags() & Pattern.CASE_INSENSITIVE).isNotZero();
        // special chars are treated literally, case is ignored
        assertThat(title.matcher("the dune (1965) saga").find()).isTrue();
        assertThat(title.matcher("Dune 1965").find()).isFalse();

        Pattern author = (Pattern) filters.get(1).get("author");
        assertThat(author.pattern()).isEqualTo(Pattern.quote("herbert"));
        assertThat(author.matcher("Frank HERBERT").find()).isTrue();
    }

    @Test
    void isbn_isExactMatchAndStripped() {
        Query query = runAndCaptureFindQuery(
                request(null, null, " 978-0441013593 ", null, null, null, null,
                        null, null, null, null));

        assertThat(andFilters(query))
                .containsExactly(new Document("isbn", "978-0441013593"));
    }

    @Test
    void yearRange_bothBounds() {
        Query query = runAndCaptureFindQuery(
                request(null, null, null, 1990, 2000, null, null, null, null, null, null));

        assertThat(andFilters(query)).containsExactly(
                new Document("publishedYear", new Document("$gte", 1990).append("$lte", 2000)));
    }

    @Test
    void yearRange_onlyLowerBound() {
        Query query = runAndCaptureFindQuery(
                request(null, null, null, 1990, null, null, null, null, null, null, null));

        assertThat(andFilters(query)).containsExactly(
                new Document("publishedYear", new Document("$gte", 1990)));
    }

    @Test
    void priceRange_onlyUpperBound() {
        BigDecimal max = new BigDecimal("25.00");
        Query query = runAndCaptureFindQuery(
                request(null, null, null, null, null, null, max, null, null, null, null));

        assertThat(andFilters(query)).containsExactly(
                new Document("price", new Document("$lte", max)));
    }

    @Test
    void allFilters_areCombinedWithAnd() {
        Query query = runAndCaptureFindQuery(request("dune", "herbert", "123", 1960, 1970,
                BigDecimal.ONE, BigDecimal.TEN, null, null, null, null));

        List<Document> filters = andFilters(query);
        assertThat(filters).hasSize(5);
        assertThat(filters).extracting(d -> d.keySet().iterator().next())
                .containsExactly("title", "author", "isbn", "publishedYear", "price");
    }

    @Test
    void sortingAndPaging_areApplied_withIdTieBreaker() {
        Query query = runAndCaptureFindQuery(
                request(null, null, null, null, null, null, null, 40, 10, "price", "DESC"));

        assertThat(query.getSkip()).isEqualTo(40);
        assertThat(query.getLimit()).isEqualTo(10);
        assertThat(query.getSortObject())
                .isEqualTo(new Document("price", -1).append("_id", 1));
    }

    @Test
    void count_isExecutedBeforePagingIsApplied() {
        // the same Query instance is mutated after count(), so snapshot its state at call time
        long[] skipAtCount = new long[1];
        int[] limitAtCount = new int[1];
        when(mongoTemplate.count(any(Query.class), eq(Book.class))).thenAnswer(inv -> {
            Query q = inv.getArgument(0);
            skipAtCount[0] = q.getSkip();
            limitAtCount[0] = q.getLimit();
            return 100L;
        });
        when(mongoTemplate.find(any(Query.class), eq(Book.class))).thenReturn(List.of());

        bookSearchQuery.run(request(null, null, null, null, null, null, null, 40, 10, null, null));

        assertThat(skipAtCount[0]).isZero();
        assertThat(limitAtCount[0]).isZero();
    }

    @Test
    void mapsResultsToPageResponse_withHasMore() {
        Book b1 = book("1", "Dune");
        Book b2 = book("2", "Dune Messiah");
        when(mongoTemplate.count(any(Query.class), eq(Book.class))).thenReturn(5L);
        when(mongoTemplate.find(any(Query.class), eq(Book.class))).thenReturn(List.of(b1, b2));

        PageResponseDto<BookDto> page = bookSearchQuery.run(
                request("dune", null, null, null, null, null, null, 0, 2, null, null));

        assertThat(page.items()).containsExactly(BookDto.from(b1), BookDto.from(b2));
        assertThat(page.total()).isEqualTo(5);
        assertThat(page.start()).isZero();
        assertThat(page.limit()).isEqualTo(2);
        assertThat(page.hasMore()).isTrue();
    }

    @Test
    void lastPage_hasNoMore() {
        when(mongoTemplate.count(any(Query.class), eq(Book.class))).thenReturn(3L);
        when(mongoTemplate.find(any(Query.class), eq(Book.class)))
                .thenReturn(List.of(book("3", "Children of Dune")));

        PageResponseDto<BookDto> page = bookSearchQuery.run(
                request(null, null, null, null, null, null, null, 2, 2, null, null));

        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).isFalse();
    }

    @Test
    void invalidSortDirection_throwsBeforeFind() {
        when(mongoTemplate.count(any(Query.class), eq(Book.class))).thenReturn(0L);

        assertThatThrownBy(() -> bookSearchQuery.run(
                request(null, null, null, null, null, null, null, null, null, null, "sideways")))
                .isInstanceOf(IllegalArgumentException.class);

        verify(mongoTemplate, never()).find(any(Query.class), eq(Book.class));
    }
}
