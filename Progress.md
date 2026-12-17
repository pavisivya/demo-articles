# Progress Tracker — Articles-Demo

> Task definitions: [ImplementationPlan.md](ImplementationPlan.md) · Design: [Design.md](Design.md)
>
> **Update this file at the end of every task** (status, Resume Here, Session Log), then commit.

---

## Resume Here

- **Current phase:** Phase 2 ✅ complete → Phase 3 (hardening) next
- **Next task:** `P3-01` Caching (Phase 3, not yet planned in detail)
- **State of tree:** Phases 1–2 complete on branch `phase-1-implementation`; 108 tests green locally (JDK 25) and in Docker (JDK 21).
- **Notes for next session:** Local machine has JDK 25 — project compiles with `--release 21`; Maven 3.9.11 and Docker 28.5 available.

---

## Phase 1 — Implementation & Unit Tests

| ID | Task | Status | Commit | Notes |
|----|------|--------|--------|-------|
| P1-01 | Project scaffold | ✅ Done | (see git log) | Spring Boot 3.5.16, wrapper Maven 3.9.11 (script-only) |
| P1-02 | Configuration properties & profiles | ✅ Done | (see git log) | Virtual threads on; cache block present but unused |
| P1-03 | Upstream DTOs | ✅ Done | (see git log) | Field names verified against live API |
| P1-04 | HTTP client & execution infrastructure | ✅ Done | (see git log) | Retries IO/timeout/5xx/429; permit held only in-flight |
| P1-05 | ArticleUsersClient | ✅ Done | (see git log) | Encoding test verified by mutation (raw queryParam fails on a+b) |
| P1-06 | ArticlesClient | ✅ Done | (see git log) | Asserts no parameter injection via author |
| P1-07 | HistoryAssembler | ✅ Done | (see git log) |  |
| P1-08 | AuthorHistoryService | ✅ Done | (see git log) | FailFastScope stands in for preview StructuredTaskScope |
| P1-09 | REST controller & error handling | ✅ Done | (see git log) | Upstream error details logged, not returned |
| P1-10 | End-to-end integration test | ✅ Done | (see git log) | Fixtures in src/test/resources/wiremock/__files |
| P1-11 | Observability basics | ✅ Done | (see git log) | Request ID propagated into fan-out threads via MDC copy |
| P1-12 | Code quality gate | ✅ Done | (see git log) | JaCoCo 0.8.16, 80% line gate (actual 91.1%); Mockito as agent |
| P1-13 | README & Phase 1 wrap-up | ✅ Done | (see git log) | README verified against live run |
| P1-14 | Adaptive concurrency & 429 handling | ✅ Done | (see git log) | AIMD limiter min/max; Retry-After + exp. backoff w/ jitter (per-page config field added here, used in P1-15) |
| P1-15 | Send `per_page` | ✅ Done | (see git log) | Template variable; tests assert per_page on the wire |

**Phase 1 progress:** 15 / 15

## Phase 2 — Docker

| ID | Task | Status |
|----|------|--------|
| P2-01 | Dockerfile | ✅ Done | Multi-stage, layered jar, non-root, healthcheck; image verified live |
| P2-02 | docker-compose | ✅ Done | HOST_PORT configurable; all settings as env vars |
| P2-03 | Tests in Docker | ✅ Done | `docker compose run --rm tests` and `docker build --target test .`; 108 tests on JDK 21 |
| P2-04 | README Docker section | ✅ Done | Run/test/config-override instructions |

## Phase 3 — Hardening (not started)

| ID | Task | Status |
|----|------|--------|
| P3-01 | Caching | ⬜ Todo |
| P3-02 | Metrics | ⬜ Todo |
| P3-03 | Live smoke test | ⬜ Todo |
| P3-04 | Cloud logging / Helm values mapping | ⬜ Todo |

Legend: `⬜ Todo` · `🟡 In progress` · `✅ Done` · `⛔ Blocked`

---

## Decisions / Deviations

Record anything that differs from Design.md or ImplementationPlan.md here.

| Date | Task | Decision / Deviation | Reason |
|------|------|----------------------|--------|
| 2026-12-17 | — | Design decisions finalized (Design.md §12) | User review |
| 2026-12-17 | — | URL encoding: outbound URLs built only from URI template variables; exact-wire-format tests added to P1-05/06; inbound path handling test added to P1-09 (Design §4.1) | Avoid double-encoding, `+`/`&` handling and parameter injection |
| 2026-12-17 | P1-03 | Live API check: upstream ignores `per_page` (always 10); username/author filters are exact match; out-of-range page returns empty `data`. Design §5 item 4 (larger page size) dropped. | Verified with curl against jsonmock |
| 2026-12-17 | P1-08 | `total_pages > max-pages` fails the request (502) instead of truncating the history | Truncation would silently return incomplete data |
| 2026-12-17 | P1-08 | Custom `FailFastScope` (CompletableFuture + cancel(true)) used for fail-fast | `StructuredTaskScope` is still preview in Java 21 |
| 2026-12-17 | P1-14 | Concurrency adapts between min/max bounds on 429 (user review) | Back off when throttled, recover automatically |
| 2026-12-17 | P1-15 | `per_page` sent even though upstream ignores it (reverses the P1-03 drop) | Ready if the API starts honoring it |

---

## Session Log

| Date | Summary |
|------|---------|
| 2026-12-17 | Design.md drafted and clarified; ImplementationPlan.md and Progress.md created; README updated with local test instructions. Next: P1-01. |
| 2026-12-17 | Phase 1 implemented (P1-01..P1-13) on branch `phase-1-implementation`. 89 tests, 91% line coverage. Verified live against jsonmock: `coloneltcb` (2 pages) matches an independent calculation. Note: on this machine a Docker container also listens on 127.0.0.1:8080; use `SERVER_PORT` or `[::1]`. Next: Phase 2 (P2-01). |
| 2026-12-17 | Review follow-ups: P1-14 adaptive concurrency (min/max, 429 halving, Retry-After, exponential backoff + jitter) and P1-15 `per_page` sent. 108 tests green. **Incident:** stopping the app by port lookup hit Docker Desktop's backend (Docker also listens on 127.0.0.1:8080 and :8081), which stopped Docker. Always stop the app by its logged PID. |
| 2026-12-17 | Phase 2 done: Dockerfile (build/test/runtime stages, layered jar, non-root, healthcheck), docker-compose (`app` + on-demand `tests`), README Docker section. Verified: container healthy, live `coloneltcb` result matches, graceful shutdown on SIGTERM, 108 tests pass in Docker. Next: Phase 3. |
