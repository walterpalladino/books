# Books API

A Spring Boot 4 REST API for a book catalog. Books are stored in **MongoDB**, and search results are cached in
**Redis** in two ways, so you can compare them:

- **Spring Cache:** `@Cacheable` / `@CacheEvict` on `BookService`, backed by `RedisCacheManager`.
- **Manual caching:** `BookTemplateSearchService` reads and writes Redis directly through `RedisTemplate`.

Creating a book clears both caches.

## Tech stack

| | |
|---|---|
| Language | Java 25 |
| Framework | Spring Boot 4.2 (Web MVC, Validation, Cache) |
| Database | MongoDB 8 (Spring Data MongoDB: `MongoRepository` + `MongoTemplate`) |
| Cache | Redis 7 (Spring Data Redis, Lettuce client) |
| Build | Maven (wrapper included) |
| Tests | JUnit 5, Mockito, AssertJ, Testcontainers |

## Prerequisites

- JDK 25 or newer
- Docker, for MongoDB and Redis when running the app and for the integration tests
- `jq` (optional), to pretty-print the curl output below

## Running the application

`compose.yml` defines MongoDB (`localhost:27017`, database `demo`) and Redis (`localhost:6379`). With
`spring-boot-docker-compose` on the classpath, Spring Boot starts these containers for you when the app starts:

```bash
./mvnw spring-boot:run
```

To manage the containers yourself instead:

```bash
docker compose up -d
./mvnw spring-boot:run
```

The API is served at `http://localhost:8080`.

### Seeding sample data

To insert 100 generated books on startup, set `app.seed.books=true`. The seed is deterministic (fixed random seed)
and is skipped if the collection already has documents.

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments=--app.seed.books=true
```

## Configuration

Main settings in `src/main/resources/application.yaml`:

| Property | Default | Description |
|---|---|---|
| `spring.mongodb.uri` | `mongodb://localhost:27017/demo` | MongoDB connection |
| `spring.data.mongodb.auto-index-creation` | `true` | Creates the unique index on `isbn` |
| `spring.data.redis.host` / `port` | `localhost` / `6379` | Redis connection |
| `spring.cache.redis.time-to-live` | `10m` | Cache entry expiry |
| `app.seed.books` | `false` | Seed 100 sample books on startup |

## API

All endpoints accept and return JSON.

### `POST /api/books` — create a book

| Field | Type | Rules |
|---|---|---|
| `title` | string | required, max 200 characters (leading and trailing spaces are removed) |
| `author` | string | required, max 120 characters (leading and trailing spaces are removed) |
| `isbn` | string | required, ISBN-10 or ISBN-13, digits only, no hyphens; must be unique |
| `publishedYear` | integer | optional, 1450–2100 |
| `price` | decimal | optional, ≥ 0, up to 8 integer digits and 2 decimals |

Responses:

- `201 Created`, with a `Location: /api/books/{id}` header and the created book in the body
- `400 Bad Request` when validation fails
- `409 Conflict` (`application/problem+json`, title `Duplicate ISBN`) when the ISBN already exists

### `POST /api/books/search` — search (Spring Cache)
### `POST /api/books/search/manual` — search (manual `RedisTemplate` cache)

Both endpoints take the same request body and return the same response. Every field is optional:

| Field | Type | Behaviour |
|---|---|---|
| `title` | string | contains, case-insensitive |
| `author` | string | contains, case-insensitive |
| `isbn` | string | exact match |
| `yearFrom`, `yearTo` | integer | inclusive range; `yearTo` must be ≥ `yearFrom` |
| `priceMin`, `priceMax` | decimal | inclusive range, ≥ 0; `priceMax` must be ≥ `priceMin` |
| `start` | integer | offset, ≥ 0 (default `0`) |
| `limit` | integer | page size, 1–100 (default `20`) |
| `sortBy` | string | `title` (default), `author`, `publishedYear`, `price`, `createdAt` |
| `sortDir` | string | `asc` (default) or `desc`, case-insensitive |

Response:

```json
{
  "items": [
    {
      "id": "…",
      "title": "…",
      "author": "…",
      "isbn": "…",
      "publishedYear": 1965,
      "price": 9.99,
      "createdAt": "…",
      "updatedAt": "…"
    }
  ],
  "total": 42,
  "start": 0,
  "limit": 20,
  "hasMore": true
}
```

Results with equal sort values are ordered by `_id`, so paging is stable. An invalid request returns
`400 Bad Request` and is not cached.

### Caching

| Endpoint | Redis key | TTL |
|---|---|---|
| `/api/books/search` | `books-search::<cacheKey>` | 10 min |
| `/api/books/search/manual` | `books-search-manual::<cacheKey>` | 10 min |

The cache key is built from the normalized request, so searches that differ only in letter case or surrounding
spaces in `title` / `author` share one entry. Creating a book clears both caches before the response is returned.
If Redis is unavailable, the manual endpoint falls back to MongoDB.

To look at the cache:

```bash
docker compose exec redis redis-cli --scan --pattern 'books-search*'
```

## Testing

```bash
./mvnw test
```

Docker must be running. The tests are:

| Test | Kind | What it covers |
|---|---|---|
| `BookSearchQueryTest` | Unit (Mockito) | How Mongo queries, sorting and paging are built |
| `BookServiceTest` | Unit + Spring context with in-memory cache | Saving, publishing the change event, `@Cacheable` / `@CacheEvict` behaviour |
| `BooksControllerIntegrationTest` | End-to-end (real HTTP server, real MongoDB and Redis) | All endpoints, validation, duplicate ISBNs, search behaviour and Redis caching for both search endpoints |
| `BooksApplicationTests` | Smoke | The application context starts |

The Spring Boot tests get MongoDB and Redis from Testcontainers through the shared `TestcontainersConfiguration`.
They don't use the `compose.yml` services and don't need anything running on ports 27017 or 6379.

To run only the integration test:

```bash
./mvnw test -Dtest=BooksControllerIntegrationTest
```

## Manual testing with curl

With the application running (seed data makes the searches more interesting):

### Create a book

```bash
curl -i -X POST http://localhost:8080/api/books \
-H "Content-Type: application/json" \
-d '{"title":"The Hobbit","author":"J.R.R. Tolkien","isbn":"9780547928227","publishedYear":1937,"price":14.99}'
```

### Search

By author, sorted by year (newest first):

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d '{"author":"silva","start":0,"limit":10,"sortBy":"publishedYear","sortDir":"desc"}' | jq
```

By author, limited page size:

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d '{"author":"silva","limit":5}' | jq
```

By year range:

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d '{"yearFrom":"1978","yearTo":"1988"}' | jq
```

By year and price range:

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d '{"yearFrom":1990,"yearTo":2010,"priceMin":0,"priceMax":100}' | jq
```

Request body read from a file (`http/search.json`, which you need to create):

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d @http/search.json | jq
```

### Validation errors (expect `400 Bad Request`)

Unsupported sort field:

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d '{"sortBy":"isbn"}' | jq
```

Inverted year and price ranges:

```bash
curl -s -X POST http://localhost:8080/api/books/search \
-H "Content-Type: application/json" \
-d '{"yearFrom":2000,"yearTo":1990,"priceMin":50,"priceMax":10}' | jq
```
