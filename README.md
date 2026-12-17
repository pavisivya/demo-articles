# demo-articles (Articles-Demo)

Spring Boot service that builds an author's **history** from the HackerRank jsonmock APIs. The history is the author's `about` text followed by the title of each of their articles, across all pages.

```
GET /api/v1/authors/{username}/history   →   ["<about>", "<title 1>", "<title 2>", ...]
```

> **Status:** Phase 1 (implementation and unit tests) is complete. Docker (Phase 2) is next. See [Progress.md](Progress.md).

## Documentation

| File | Purpose |
|------|---------|
| [Requirements.md](Requirements.md) | Original requirements |
| [Design.md](Design.md) | High-level design and decisions |
| [ImplementationPlan.md](ImplementationPlan.md) | Phased task plan |
| [Progress.md](Progress.md) | Task status tracker and resume point |

---

## Prerequisites

| Tool | Version | Check |
|------|---------|-------|
| JDK | 21 or newer (compiled with `--release 21`; also tested on JDK 25) | `java -version` |
| Maven | Optional: the bundled wrapper `./mvnw` downloads the right version | `./mvnw -v` |
| Docker | Phase 2 only | `docker --version` |

---

## Running Tests Locally

All tests are offline. Upstream APIs are stubbed with WireMock, so you don't need network access to the real API.
The first run needs internet access to download Maven and the project dependencies.

```bash
# Run all unit and integration tests
./mvnw test

# Clean build, run all tests, generate the coverage report and enforce the 80% line-coverage gate
./mvnw clean verify
# Coverage report: target/site/jacoco/index.html

# Run a single test class
./mvnw test -Dtest=HistoryAssemblerTest

# Run a single test method
./mvnw test -Dtest=AuthorHistoryServiceTest#failsWholeRequestWhenOnePageFails

# Quiet output (prints failures only)
./mvnw -q test
```

Test reports are written to `target/surefire-reports/`.

| Test class | Type | Covers |
|------------|------|--------|
| `HistoryAssemblerTest` | Unit | about / title / story_title rules, blank handling, ordering |
| `AuthorHistoryServiceTest` | Unit (mocked clients) | parallel fan-out, page ordering, 404 rule, fail-fast cancellation, timeouts, max-pages |
| `UpstreamHttpExecutorTest` | WireMock | retries (5xx / 429 / timeout), no retry on 4xx, concurrency limit, `Retry-After`, backoff |
| `AdaptiveConcurrencyLimiterTest` | Unit | limit halves on 429, floor/ceiling, one decrease per burst, recovery, blocking |
| `ArticleUsersClientTest`, `ArticlesClientTest` | WireMock | query building, exact-match user, **URL encoding on the wire** |
| `AuthorHistoryControllerTest` | `@WebMvcTest` | bare-array response, 400 / 404 / 502 / 504 problem details, path decoding |
| `AuthorHistoryIntegrationTest` | Full stack + WireMock | multi-page happy path, 404, 502 after retries, encoded usernames |
| `ObservabilityIntegrationTest`, `RequestIdFilterTest` | Full stack / unit | health probes, `X-Request-Id` |
| `UpstreamPropertiesTest`, `DtoDeserializationTest` | Unit | config binding and validation, JSON mapping |

On Windows, use `mvnw.cmd` instead of `./mvnw`.

---

## Running the Service Locally

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Try it:

```bash
curl -s http://localhost:8080/api/v1/authors/epaga/history        # single page
curl -s http://localhost:8080/api/v1/authors/coloneltcb/history   # 2 pages, 15 entries
curl -s http://localhost:8080/api/v1/authors/nonexistentxyz/history   # 404 problem detail
curl -s http://localhost:8080/actuator/health
```

If port 8080 is already in use, pick another port:

```bash
SERVER_PORT=8081 ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Send an `X-Request-Id` header to trace a request in the logs. If you don't send one, the service generates it and returns it in the response.

| Response | Meaning |
|----------|---------|
| `200` + JSON array | History found |
| `400` | Blank username |
| `404` | Author not found (no user record and no articles) |
| `502` / `504` | Upstream failure or timeout after retries |

---

## Configuration

All settings can be overridden with environment variables. Defaults are in `src/main/resources/application.yml`.

| Env var | Default | Description |
|---------|---------|-------------|
| `SERVER_PORT` | `8080` | HTTP port |
| `UPSTREAM_BASE_URL` | `https://jsonmock.hackerrank.com` | Upstream API base URL |
| `UPSTREAM_MAX_CONCURRENCY` | `5` | Upper limit (and starting value) of parallel upstream calls, per instance |
| `UPSTREAM_MIN_CONCURRENCY` | `1` | Lower limit: on HTTP 429 the limit halves, but not below this |
| `UPSTREAM_CONCURRENCY_RECOVERY_SUCCESSES` | `10` | Consecutive successes before the limit grows by 1 |
| `UPSTREAM_CONNECT_TIMEOUT` | `2s` | Connect timeout |
| `UPSTREAM_READ_TIMEOUT` | `5s` | Read timeout per call |
| `UPSTREAM_OVERALL_TIMEOUT` | `15s` | Time budget for one whole request |
| `UPSTREAM_RETRY_MAX_ATTEMPTS` | `3` | Attempts per upstream call |
| `UPSTREAM_RETRY_BACKOFF` | `200ms` | First retry delay; doubles each retry, with jitter |
| `UPSTREAM_RETRY_MAX_BACKOFF` | `2s` | Maximum retry delay, including any `Retry-After` value |
| `UPSTREAM_PER_PAGE` | `10` | `per_page` sent on articles requests (ignored by the API today) |
| `UPSTREAM_MAX_PAGES` | `100` | Safety cap; authors with more pages get a `502` instead of a truncated list |
| `UPSTREAM_ARTICLE_USERS_PATH` | `/api/article_users` | Users API path |
| `UPSTREAM_ARTICLES_PATH` | `/api/articles` | Articles API path |
| `MANAGEMENT_ENDPOINTS` | `health,info` | Exposed actuator endpoints |

Profiles: `local` (debug logging, including per-call upstream latency) and `test` (fast timeouts, used by tests).

---

## AI Tools Used

- **Claude Code** (Anthropic): design, implementation planning, code and test generation, with human review.

## Known Limitations

- Depends on the availability of the third-party jsonmock API.
- Fail-fast: if any upstream page fails after retries, the whole request fails.
- Data may change between page requests (no snapshot consistency).
- Caching is designed but not implemented yet (Phase 3).
- The upstream currently ignores `per_page` (always 10 per page), so an author with N pages costs 1 + N calls. Pages 2..N are fetched in parallel. `per_page` is still sent, in case the API starts honoring it.
- The concurrency limit is per instance; with several pods the total load on the upstream is at most pods × `UPSTREAM_MAX_CONCURRENCY`.
- Authors with more than `UPSTREAM_MAX_PAGES` pages are rejected (`502`) rather than truncated.
- Docker setup is not done yet (Phase 2).
- No authentication on the endpoint.
- Usernames containing `/` are not supported in the request path.
