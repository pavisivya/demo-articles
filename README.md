# demo-articles (Articles-Demo)

Spring Boot service that builds an author's **history** from the HackerRank jsonmock APIs. The history is the author's `about` text followed by the title of each of their articles, across all pages.

```
GET /api/v1/authors/{username}/history   →   ["<about>", "<title 1>", "<title 2>", ...]
```

> **Status:** Phase 1 (implementation and unit tests) is in progress. See [Progress.md](Progress.md).
> The commands below work once task `P1-01` (project scaffold) is complete.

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
| JDK | 21 or newer (compiled with `--release 21`) | `java -version` |
| Maven | Optional: the bundled wrapper `./mvnw` downloads the right version | `./mvnw -v` |
| Docker | Phase 2 only | `docker --version` |

---

## Running Tests Locally

All tests are offline. Upstream APIs are stubbed with WireMock, so you don't need network access to the real API.

```bash
# Run all unit and integration tests
./mvnw test

# Clean build, run all tests, and generate the coverage report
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

On Windows, use `mvnw.cmd` instead of `./mvnw`.

---

## Running the Service Locally

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Try it:

```bash
curl -s http://localhost:8080/api/v1/authors/epaga/history
curl -s http://localhost:8080/actuator/health
```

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
| `UPSTREAM_MAX_CONCURRENCY` | `5` | Maximum parallel upstream calls |
| `UPSTREAM_CONNECT_TIMEOUT` | `2s` | Connect timeout |
| `UPSTREAM_READ_TIMEOUT` | `5s` | Read timeout per call |
| `UPSTREAM_OVERALL_TIMEOUT` | `15s` | Time budget for one whole request |
| `UPSTREAM_RETRY_MAX_ATTEMPTS` | `3` | Attempts per upstream call |
| `UPSTREAM_RETRY_BACKOFF` | `200ms` | Delay between retries |
| `UPSTREAM_MAX_PAGES` | `100` | Safety cap on pages fetched |

Profiles: `local` (debug logging) and `test` (WireMock).

---

## AI Tools Used

- **Claude Code** (Anthropic): design, implementation planning, code and test generation, with human review.

## Known Limitations

- Depends on the availability of the third-party jsonmock API.
- Fail-fast: if any upstream page fails after retries, the whole request fails.
- Data may change between page requests (no snapshot consistency).
- Caching is designed but not implemented yet (Phase 3).
- No authentication on the endpoint.
- Usernames containing `/` are not supported in the request path.
