package com.mongo_redis.books;


import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;


@Component
@ConditionalOnProperty(name = "app.seed.books", havingValue = "true", matchIfMissing = false)
public class BookSeedRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(BookSeedRunner.class);
    private static final int COUNT = 100;

    private static final String[] ADJECTIVES = {
            "Silent", "Hidden", "Broken", "Golden", "Forgotten", "Distant", "Burning",
            "Endless", "Crimson", "Hollow", "Last", "Wandering", "Frozen", "Secret"
    };
    private static final String[] NOUNS = {
            "River", "Kingdom", "Garden", "Signal", "Empire", "Harbor", "Library",
            "Mountain", "Algorithm", "Lighthouse", "Machine", "Orchard", "Compass", "Archive"
    };
    private static final String[] FIRST_NAMES = {
            "Ana", "Bruno", "Clara", "Diego", "Elena", "Felipe", "Grace", "Hugo",
            "Isabel", "Javier", "Laura", "Martín", "Nora", "Oscar", "Paula", "Ricardo"
    };
    private static final String[] LAST_NAMES = {
            "García", "Morgan", "Rossi", "Fischer", "Silva", "Novak", "Duarte",
            "Bennett", "Castro", "Lindqvist", "Moreau", "Tanaka", "Ortega", "Walsh"
    };

    private final MongoTemplate mongoTemplate;

    public BookSeedRunner(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
        log.info("BookSeedRunner created");
    }

    @Override
    public void run(String... args) {
        long existing = mongoTemplate.count(new org.springframework.data.mongodb.core.query.Query(), Book.class);
        if (existing > 0) {
            log.info("Book seed skipped: collection already has {} documents", existing);
            return;
        }

        Random random = new Random(42); // fixed seed -> same data every run
        Instant now = Instant.now();
        List<Book> books = new ArrayList<>(COUNT);

        for (int i = 1; i <= COUNT; i++) {
            String title = "The %s %s".formatted(pick(random, ADJECTIVES), pick(random, NOUNS));
            if (random.nextInt(4) == 0) {
                title += ", Vol. " + (random.nextInt(3) + 1);
            }
            String author = pick(random, FIRST_NAMES) + " " + pick(random, LAST_NAMES);
            int year = 1950 + random.nextInt(76); // 1950..2025
            BigDecimal price = BigDecimal.valueOf(5 + random.nextDouble() * 55)
                    .setScale(2, RoundingMode.HALF_UP);

            books.add(new Book(null, title, author, isbn13(i), year, price, now, now));
        }

        BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, Book.class);
        bulk.insert(books);
        int inserted = bulk.execute().getInsertedCount();

        log.info("Book seed complete: inserted {} books", inserted);
    }

    private static String pick(Random random, String[] values) {
        return values[random.nextInt(values.length)];
    }

    /** Builds a valid ISBN-13: 978 + 9-digit sequence + checksum digit. */
    static String isbn13(int sequence) {
        String base = "978" + "%09d".formatted(sequence);
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int digit = base.charAt(i) - '0';
            sum += (i % 2 == 0) ? digit : digit * 3;
        }
        int check = (10 - (sum % 10)) % 10;
        return base + check;
    }
}