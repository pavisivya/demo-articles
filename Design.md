# Author History Service — High-Level Design (Draft for Review)

> Status: **Draft v2 / for review**: clarifications applied (see §12). No implementation yet.
> Source: [Requirements.md](Requirements.md)

---

## 1. Goal

Expose an HTTP GET endpoint that, for a given author username, returns a `history` array of strings built from two upstream APIs:

| Step | Upstream call | What we keep |
|------|---------------|--------------|
| 1 | `GET https://jsonmock.hackerrank.com/api/article_users?username=<author>` | `about` field (skip if null/blank) |
| 2 | `GET https://jsonmock.hackerrank.com/api/articles?author=<author>&page=<n>` for every page up to `total_pages` | `title`, else `story_title`, else skip the record |

Upstream response envelope (both APIs): `page`, `per_page`, `total`, `total_pages`, `data[]`.

---

## 2. Proposed Tech Stack

| Concern | Choice | Rationale |
|---------|--------|-----------|
| Language | Java 21 | Required; gives virtual threads + records |
| Framework | Spring Boot 3.x | Profiles, externalized config, actuator health probes (Helm-friendly) |
| HTTP client | Spring `RestClient` over JDK `HttpClient` | Built-in, sync API, works well with virtual threads |
| Concurrency | Virtual threads + `Semaphore` to cap parallel upstream calls | Simple blocking code, cheap threads, configurable limit |
| Resilience | Configurable timeouts + bounded retry (Resilience4j or small in-house retry) | Upstream is a 3rd-party mock; transient failures likely |
| Caching (**designed, implemented later**) | Caffeine, TTL configurable | Reduces repeat calls for the same author |
| Build | Maven (with wrapper `mvnw`) | Required |
| Tests | JUnit 5, AssertJ, WireMock, Spring `MockMvc` | No real network calls in unit tests |
| Container | Multi-stage `Dockerfile` (Temurin 21 JRE), `docker-compose.yml` for local | Required local docker setup |

---

## 3. Architecture

```
            ┌──────────────────────────────────────────────────────┐
 Client ──► │ AuthorHistoryController   GET /api/v1/authors/{username}/history
            │            │                                         │
            │            ▼                                         │
            │ AuthorHistoryService  (orchestration, ordering,      │
            │            │           title/story_title rules)      │
            │     ┌──────┴────────┐                                │
            │     ▼               ▼                                │
            │ ArticleUsersClient  ArticlesClient                   │
            │     └──────┬────────┘                                │
            │            ▼                                         │
            │ UpstreamHttpExecutor (RestClient, semaphore,         │
            │                       timeouts, retry, metrics)      │
            └────────────┼─────────────────────────────────────────┘
                         ▼
               jsonmock.hackerrank.com
```

### Package layout (proposed)

```
com.articlesdemo            (Maven groupId: com.articlesdemo, artifactId: articles-demo)
├── api/            AuthorHistoryController, ErrorHandler (ProblemDetail)
├── service/        AuthorHistoryService, HistoryAssembler (pure mapping rules)
├── client/         ArticleUsersClient, ArticlesClient, PagedResponse<T> record, DTO records
├── config/         UpstreamProperties (@ConfigurationProperties), HttpClientConfig, ExecutorConfig
└── ArticlesDemoApplication
```

`HistoryAssembler` holds the pure business rules (about / title / story_title selection) so they are unit-testable without HTTP.

---

## 4. API Contract

The requirement says *"Return the history array"*, so the response body is a **bare JSON array of strings**, with no wrapper object.

```
GET /api/v1/authors/{username}/history
200 OK
Content-Type: application/json

["<about>", "<title 1>", "<title 2>", ...]
```

| Case | Behavior |
|------|----------|
| Author found (user record and/or articles) | `200` with the history array (may be about-only, or titles-only) |
| Author not found: no `article_users` match **and** zero articles | `404 Not Found` (ProblemDetail) |
| Blank username | `400 Bad Request` (ProblemDetail) |
| Any upstream call fails after retries | `502 Bad Gateway` (ProblemDetail), whole request fails |
| Upstream timeout | `504 Gateway Timeout` (ProblemDetail) |

Error bodies use RFC 7807 `ProblemDetail`; success bodies are the plain array.

### 4.1 URL encoding

**Inbound (our endpoint):**
- Spring decodes the `{username}` path variable once; the service works with the decoded value.
- Usernames containing `/` (raw or `%2F`) can't be routed as a single path segment, and Spring rejects encoded slashes by default. That rejection is accepted behavior (`400`/`404`), and is listed under known limitations.

**Outbound (upstream calls):**
- **Never encode by hand** (no `URLEncoder`, no string concatenation). Hand-encoding causes double encoding (`%2520`) and turns spaces into `+`.
- Build every upstream URL from a **URI template with variables** so Spring encodes each value exactly once, strictly:
  ```java
  uri -> uri.path(props.articlesPath())
            .queryParam("author", "{author}")
            .queryParam("page", "{page}")
            .queryParam("per_page", "{perPage}")
            .build(author, page, perPage)
  ```
- With template variables, Spring's `DefaultUriBuilderFactory` (`TEMPLATE_AND_VALUES` mode) encodes reserved characters: space → `%20`, `+` → `%2B`, `&` → `%26`, `=` → `%3D`, `#` → `%23`, `%` → `%25`, and non-ASCII as UTF-8 percent-encoding. So a username can never add parameters (e.g. `x&page=99`).
- Passing values directly to `queryParam(name, value)` (not as template variables) is **forbidden**, because `+` is left unencoded.
- Tests assert the **exact raw query string** WireMock receives.

---

## 5. Call Flow & Latency Optimization

Requirement: *"optimize on the number of calls to reduce latency."*

Total upstream calls are fixed at **1 (users) + N (article pages)** — we can't reduce N, but we can minimize wall-clock time:

```
t0 ──┬── GET article_users?username=X                 ┐  in parallel
     └── GET articles?author=X&page=1                 ┘
            │ (learn total_pages = N)
t1 ──────── GET pages 2..N concurrently, bounded by `max-concurrency`
            │
t2 ──────── assemble in page order → [about, titles(page1), titles(page2), ...]
```

1. **Parallel kickoff** — user lookup and article page 1 run concurrently.
2. **Fan-out remaining pages**: once `total_pages` is known, pages `2..N` are fetched in parallel, capped by an **adaptive concurrency limit** (see 5.1), so the upstream isn't overloaded.
3. **Deterministic ordering** — results are collected per page index and stitched in order regardless of completion order.
4. **Page size**: `per_page` (`upstream.per-page`, default 10) is always sent on articles requests. The live API ignores it today (always 10 per page, verified in P1-03), but it's sent in case the API starts honoring it. Page count always comes from the response's `total_pages`, so results stay correct for any page size.
5. **Cache (design only, implemented later)**: a per-author result cache (TTL) behind a `HistoryCache` interface, so it can be added without changing the service. Only successful results are cached; 404s and errors are not.
6. **Fail-fast**: if any call fails after retries, cancel outstanding calls and fail the whole request. No partial results.

Latency ≈ `RTT(page1) + ceil((N-1)/limit) × RTT` instead of `N × RTT`.

### 5.1 Adaptive concurrency and 429 handling

- One limiter per instance, shared by all incoming requests. It bounds in-flight upstream calls between `upstream.concurrency.min` and `upstream.concurrency.max` (defaults 1 and 5).
- Starts at `max`. On **429** the limit is halved, but not below `min`. A burst of 429s from calls already in flight halves it only once (epoch check).
- After `recovery-successes` (default 10) consecutive successes, the limit grows by 1, up to `max`.
- Retries (429, 5xx, I/O, timeout) wait for **`Retry-After`** when present (429/503, seconds or HTTP date). Otherwise they use **exponential backoff with jitter** starting at `retry.backoff`. Both are capped at `retry.max-backoff`.
- A permit is held only while a call is in flight, not during the retry wait.
- In a multi-pod deployment, the total load on the upstream is at most `pods × max`.

---

## 6. Business Rules (HistoryAssembler)

```
history = []
if about is not blank:          history.add(about)
for record in pages (ordered):
    if title is not blank:       history.add(title)
    elif story_title not blank:  history.add(story_title)
    else:                        skip
```

- "Blank" = `null`, empty, or whitespace-only (`String.isBlank()`).
- `about` comes from the **first record whose `username` exactly matches** the requested author. Other records are ignored.
- Values are added as returned (not trimmed).

---

## 7. Configuration (templated, profile-based)

All tunables are externalized with `${ENV_VAR:default}` placeholders so they can later be supplied by Helm `values.yaml` → ConfigMap/env.

`application.yml` (base, template):

```yaml
server:
  port: ${SERVER_PORT:8080}
  shutdown: graceful

upstream:
  base-url: ${UPSTREAM_BASE_URL:https://jsonmock.hackerrank.com}
  article-users-path: ${UPSTREAM_ARTICLE_USERS_PATH:/api/article_users}
  articles-path: ${UPSTREAM_ARTICLES_PATH:/api/articles}
  per-page: ${UPSTREAM_PER_PAGE:10}
  concurrency:
    min: ${UPSTREAM_MIN_CONCURRENCY:1}
    max: ${UPSTREAM_MAX_CONCURRENCY:5}
    recovery-successes: ${UPSTREAM_CONCURRENCY_RECOVERY_SUCCESSES:10}
  connect-timeout: ${UPSTREAM_CONNECT_TIMEOUT:2s}
  read-timeout: ${UPSTREAM_READ_TIMEOUT:5s}
  overall-timeout: ${UPSTREAM_OVERALL_TIMEOUT:15s}
  retry:
    max-attempts: ${UPSTREAM_RETRY_MAX_ATTEMPTS:3}
    backoff: ${UPSTREAM_RETRY_BACKOFF:200ms}
    max-backoff: ${UPSTREAM_RETRY_MAX_BACKOFF:2s}
  max-pages: ${UPSTREAM_MAX_PAGES:100}   # safety guard against runaway pagination

cache:                                   # designed now, implemented later
  enabled: ${CACHE_ENABLED:false}
  ttl: ${CACHE_TTL:5m}
  max-size: ${CACHE_MAX_SIZE:1000}

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

Profiles:

| Profile | File | Purpose |
|---------|------|---------|
| `local` | `application-local.yml` | Debug logging, lower timeouts, human-readable logs |
| `test` | `application-test.yml` | Points `base-url` to WireMock |
| (future) `cloud` | supplied by Helm | JSON logs, values from ConfigMap/Secrets |

Config is bound to a validated `@ConfigurationProperties` record (`@Validated`, e.g. `1 <= concurrency.min <= concurrency.max`, `backoff <= max-backoff`).

---

## 8. Cloud / Helm Readiness (design only, Helm chart out of scope)

- Stateless service; horizontal scaling friendly.
- Liveness/readiness via `/actuator/health/liveness` and `/readiness`.
- All config via env vars (12-factor); no secrets required (upstream is public).
- Graceful shutdown enabled.
- Container: non-root user, small JRE base image, `JAVA_TOOL_OPTIONS` for container-aware memory (`-XX:MaxRAMPercentage`).
- Structured logging with a correlation/request ID.
- Metrics via Micrometer (upstream call latency, error counts).
- Placeholder `deploy/helm/` folder may be scaffolded later — not in this scope.

---

## 9. Testing Strategy

| Layer | Tool | Coverage |
|-------|------|----------|
| `HistoryAssembler` | JUnit 5 | title / story_title / both blank / about blank / ordering |
| Clients | WireMock | Pagination, URL encoding, retries, timeouts, malformed JSON |
| Service | WireMock or mocked clients | Parallelism respects `max-concurrency`, page ordering preserved, fail-fast |
| Controller | `@WebMvcTest` + MockMvc | 200 (bare array) / 400 / 404 / 502 / 504 contracts |
| Integration (optional) | `@SpringBootTest` + WireMock | End-to-end with `test` profile |

- `mvn test` runs everything offline (no live calls).
- Optional tagged live smoke test against the real jsonmock API, excluded by default.
- Tests also runnable inside Docker (`docker compose run tests` or multi-stage build target).

---

## 10. Repository Layout & Deliverables

```
.
├── README.md            setup, run, test, config reference, AI tools used, known limitations
├── Design.md            this document
├── Requirements.md
├── pom.xml / mvnw
├── Dockerfile
├── docker-compose.yml
└── src/{main,test}/...
```

README will include: local setup (Maven & Docker), how to run tests, configuration table, AI tools used (Claude Code), known limitations.

Deliverable scope: the **Git repository only** (no hosted deployment). No credentials or secrets are committed.

---

## 11. Known Limitations / Risks (initial)

- Upstream is a third-party mock; availability and rate limits are outside our control.
- Data may shift between page requests (no snapshot consistency).
- If `article_users` returns several records, only the first exact username match is used.
- No auth on our endpoint (assumed acceptable for the exercise).
- Fail-fast means one bad upstream page fails the whole request.
- Caching is designed but not implemented in the first version.

---

## 12. Decisions Log

| # | Question | Decision |
|---|----------|----------|
| 1 | Framework | Spring Boot 3.x |
| 2 | Multiple `article_users` records | Use the first exact username match |
| 3 | Unknown author | `404 Not Found` (no user match and zero articles) |
| 4 | Partial upstream failure | Fail the whole request (`502` / `504`) |
| 5 | Whitespace-only values | Treated as empty |
| 6 | Response format | Bare JSON array of strings, per *"Return the history array"* |
| 7 | Submission | Git repository only |
| 8 | Caching | In the design; implemented later |
| 9 | Naming | Project `Articles-Demo`: artifactId `articles-demo`, groupId/package `com.articlesdemo` |
