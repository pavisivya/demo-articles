# Implementation Plan — Articles-Demo

> Companion docs: [Design.md](Design.md) (what & why) · [Progress.md](Progress.md) (status tracker, **update after every task**)
>
> This file defines **what each task is**. Task status lives only in `Progress.md`.

---

## How to Resume (for a new session)

1. Open [Progress.md](Progress.md) → read **"Resume Here"** and the **Session Log**.
2. Run `git log --oneline` → each finished task is committed as `[P1-xx] <summary>`.
3. Run `./mvnw -q test` to confirm the tree is green before continuing.
4. Pick the first task in `Progress.md` that is not `✅ Done`, read its definition below, and work to its **Done when** criteria.
5. When it's finished: tick it in `Progress.md`, update "Resume Here", add a Session Log line, commit.

### Conventions

- **One task = one commit**, message prefix `[P1-xx]`.
- A task is **Done** only when its *Done when* criteria hold **and** `./mvnw test` passes.
- Status markers: `⬜ Todo` · `🟡 In progress` · `✅ Done` · `⛔ Blocked`.
- Don't change decisions in Design.md §12 without noting it in Progress.md → *Decisions / Deviations*.

---

## Phases Overview

| Phase | Goal | Scope |
|-------|------|-------|
| **Phase 1** | Working service + unit tests, run locally with Maven | P1-01 … P1-15 |
| Phase 2 | Local Docker setup | Dockerfile, docker-compose, tests in Docker |
| Phase 3 | Hardening / cloud direction | Caching, metrics, live smoke test, Helm-ready touches |

Only Phase 1 is planned in detail. Phases 2–3 are listed at the end for context.

---

## Phase 1 — Implementation & Unit Tests (local)

Package root: `com.articlesdemo` · groupId `com.articlesdemo` · artifactId `articles-demo`

### P1-01 Project scaffold
- **Depends on:** —
- **Work:**
  - `pom.xml`: Spring Boot 3.x parent, `maven.compiler.release=21`; deps: `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-actuator`, `spring-boot-configuration-processor`; test deps: `spring-boot-starter-test`, WireMock (`org.wiremock:wiremock-standalone`).
  - Maven wrapper (`mvnw`, `.mvn/`).
  - `ArticlesDemoApplication` main class.
  - `.gitignore` (target/, IDE files), `.editorconfig`.
  - Context-loads smoke test.
- **Done when:** `./mvnw clean test` passes on a clean checkout.

### P1-02 Configuration properties & profiles
- **Depends on:** P1-01
- **Work:**
  - `config/UpstreamProperties` — `@ConfigurationProperties("upstream")` + `@Validated` record: base-url, paths, max-concurrency (≥1), connect/read/overall timeouts, retry (max-attempts ≥1, backoff), max-pages (≥1).
  - `application.yml` with `${ENV:default}` placeholders exactly as in Design §7 (cache block present but unused).
  - `application-local.yml` (debug logging), `src/test/resources/application-test.yml`.
  - Enable virtual threads: `spring.threads.virtual.enabled=true`.
- **Done when:** Test verifies binding of defaults and that an invalid value (e.g. `max-concurrency=0`) fails startup.

### P1-03 Upstream DTOs
- **Depends on:** P1-01
- **Work:** `client/` records — `PagedResponse<T>(page, perPage, total, totalPages, List<T> data)`, `ArticleUser(username, about, …)`, `Article(title, storyTitle, …)`. Jackson `SNAKE_CASE` mapping, `@JsonIgnoreProperties(ignoreUnknown = true)`, null `data` → empty list.
- **Done when:** JSON deserialization tests using sample payloads (incl. nulls / missing fields) pass.

### P1-04 HTTP client & execution infrastructure
- **Depends on:** P1-02
- **Work:**
  - `config/HttpClientConfig` — `RestClient` bean on JDK `HttpClient` with connect/read timeouts from properties.
  - `client/UpstreamHttpExecutor` — wraps a GET call with:
    - global `Semaphore(max-concurrency)` limiting in-flight upstream calls,
    - retry on IOException / 5xx / timeout (max-attempts, fixed backoff); no retry on 4xx,
    - exception mapping → `UpstreamException` (→502) and `UpstreamTimeoutException` (→504).
  - Virtual-thread `ExecutorService` bean for fan-out.
- **Done when:** Unit tests (WireMock) cover: success, retry-then-success, retries exhausted → `UpstreamException`, read timeout → `UpstreamTimeoutException`, 4xx not retried, concurrency never exceeds limit.

### P1-05 ArticleUsersClient
- **Depends on:** P1-03, P1-04
- **Work:** `findAbout(username)` → `Optional<ArticleUser>`; calls `article_users?username={username}` using **URI template variables only** (Design §4.1; no `URLEncoder`, no string concatenation); returns the **first exact `username` match** (Design §6).
- **Done when:** WireMock tests: match found, no records, multiple records (first exact match chosen), non-matching usernames ignored, plus a parameterized encoding test that asserts the exact raw query WireMock receives (see *Encoding test cases* below).

### P1-06 ArticlesClient
- **Depends on:** P1-03, P1-04
- **Work:** `fetchPage(author, page)` → `PagedResponse<Article>`; calls `articles?author={author}&page={page}` using **URI template variables only** (Design §4.1).
- **Done when:** WireMock tests: correct query params, page parsing, empty `data`, plus the same parameterized encoding test (injection case: `x&page=99` must produce exactly one `page` param).

> **Encoding test cases (P1-05, P1-06):**
>
> | Input | Expected on the wire |
> |-------|----------------------|
> | `epaga` | `epaga` |
> | `john doe` | `john%20doe` |
> | `a+b` | `a%2Bb` |
> | `x&page=99` | `x%26page%3D99` |
> | `50%` | `50%25` |
> | `a#b` | `a%23b` |
> | `José` | `Jos%C3%A9` |

### P1-07 HistoryAssembler (pure business rules)
- **Depends on:** P1-03
- **Work:** `service/HistoryAssembler.assemble(Optional<String> about, List<List<Article>> pagesInOrder)` → `List<String>` per Design §6 (blank = `isBlank()`, values not trimmed).
- **Done when:** Unit tests: about present/blank/null; title used; fallback to story_title; both blank → skipped; whitespace-only treated blank; order preserved across pages.

### P1-08 AuthorHistoryService (orchestration)
- **Depends on:** P1-05, P1-06, P1-07
- **Work:**
  1. Kick off user lookup and articles page 1 **in parallel**.
  2. Read `total_pages`; guard with `max-pages`.
  3. Fetch pages 2..N in parallel (bounded by executor semaphore).
  4. Collect results **by page index**; assemble.
  5. **Fail-fast:** first failure cancels remaining futures and rethrows.
  6. Enforce `overall-timeout` → `UpstreamTimeoutException`.
  7. No user match **and** `total == 0` → `AuthorNotFoundException` (→404).
- **Done when:** Tests (mocked clients) cover: single page, multi-page ordering with out-of-order completion, user-only, articles-only, not found, one page fails → whole call fails, overall timeout, `max-pages` guard, page-1 and user call issued concurrently.

### P1-09 REST controller & error handling
- **Depends on:** P1-08
- **Work:**
  - `api/AuthorHistoryController` — `GET /api/v1/authors/{username}/history` → `List<String>` (bare JSON array).
  - Blank username → 400.
  - Tests: an encoded inbound path (`/authors/john%20doe/history`) is decoded once and reaches the service as `john doe`; a path with `/` or `%2F` in the username is rejected (no 5xx).
  - `api/GlobalExceptionHandler` (`@RestControllerAdvice`) → `ProblemDetail`: 400 / 404 / 502 / 504.
- **Done when:** `@WebMvcTest` tests assert status codes, bare-array body, and ProblemDetail shape.

### P1-10 End-to-end integration test
- **Depends on:** P1-09
- **Work:** `@SpringBootTest(webEnvironment=RANDOM_PORT)` + WireMock with `test` profile; realistic multi-page fixtures in `src/test/resources/wiremock/`.
- **Done when:** E2E tests pass for: happy path (multi-page), 404, upstream 500 → 502. No real network access.

### P1-11 Observability basics
- **Depends on:** P1-09
- **Work:** Actuator health with liveness/readiness probes; request-scoped correlation ID (MDC filter, `X-Request-Id`); log upstream call URL/page/latency at DEBUG.
- **Done when:** Test hits `/actuator/health/liveness` → 200; correlation ID echoed in response header.

### P1-12 Code quality gate
- **Depends on:** P1-10
- **Work:** Add JaCoCo report to `verify`; tidy code; ensure no secrets / hardcoded URLs outside config.
- **Done when:** `./mvnw clean verify` green; coverage report generated at `target/site/jacoco/index.html`.

### P1-13 README & Phase 1 wrap-up
- **Depends on:** P1-12
- **Work:** Verify README commands work exactly as written; fill in config table, AI tools used, known limitations; mark Phase 1 complete in Progress.md.
- **Done when:** A fresh clone following README can run tests and the app locally.

### P1-14 Adaptive concurrency & 429 handling
- **Depends on:** P1-04
- **Work:**
  - Replace the fixed semaphore with `client/AdaptiveConcurrencyLimiter`, bounded by two settings:
    - `upstream.concurrency.min` (`UPSTREAM_MIN_CONCURRENCY`, default 1): the lower limit,
    - `upstream.concurrency.max` (`UPSTREAM_MAX_CONCURRENCY`, default 5): the upper limit and starting value.
  - On **429**: halve the limit (not below min). Only one decrease per "epoch", so a burst of 429s from calls already in flight halves it once, not repeatedly.
  - On **success**: after `upstream.concurrency.recovery-successes` (default 10) consecutive successes, raise the limit by 1 (not above max).
  - Retry wait: honor **`Retry-After`** (seconds or HTTP date) on 429/503, capped at `upstream.retry.max-backoff`; otherwise **exponential backoff with jitter** from `retry.backoff` up to `retry.max-backoff`.
  - Validation: `1 ≤ min ≤ max`.
  - Log limit changes at INFO.
- **Done when:** Limiter unit tests (halve, floor, one decrease per epoch, recovery, ceiling, blocking/unblocking, interrupt) and executor tests (429 lowers the limit, `Retry-After` honored and capped, backoff bounds) pass.

### P1-15 Send `per_page`
- **Depends on:** P1-06
- **Work:** `upstream.per-page` (`UPSTREAM_PER_PAGE`, default 10) is always sent on articles requests as a URI template variable (`author`, `page`, `per_page`). The upstream ignores it today; it's sent in case the API starts honoring it. Page count still comes from `total_pages` in the response, so results stay correct for any page size.
- **Done when:** Wire-format tests assert `per_page` is present; existing stubs updated; config binding test covers it.

### Dependency graph

```
P1-01 ─┬─ P1-02 ── P1-04 ─┬─ P1-05 ─┐
       │                  └─ P1-06 ─┤
       └─ P1-03 ──────────── P1-07 ─┴─ P1-08 ── P1-09 ─┬─ P1-10 ── P1-12 ── P1-13
                                                       └─ P1-11
P1-04 ── P1-14        P1-06 ── P1-15
```

---

## Later Phases (outline only)

### Phase 2 — Docker (local)
- P2-01 Multi-stage `Dockerfile` (Maven build → Temurin 21 JRE, non-root, `MaxRAMPercentage`).
- P2-02 `docker-compose.yml` (app + env overrides, `local` profile).
- P2-03 Run unit tests inside Docker (build stage target or `compose run tests`).
- P2-04 README Docker section.

### Phase 3 — Hardening / cloud direction
- P3-01 Caching (Caffeine) behind `HistoryCache` interface, per Design §5.
- P3-02 Micrometer metrics for upstream calls; Prometheus endpoint.
- P3-03 Tagged live smoke test against real jsonmock API (excluded by default).
- P3-04 JSON structured logging for `cloud` profile; Helm-ready values mapping doc.
