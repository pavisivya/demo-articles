package com.articlesdemo.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.articlesdemo.config.HttpClientConfig;
import com.articlesdemo.config.UpstreamProperties;
import com.articlesdemo.support.TestUpstream;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

class UpstreamHttpExecutorTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().containerThreads(50)).build();

    private static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() {};

    private UpstreamHttpExecutor executor() {
        return TestUpstream.executor(TestUpstream.props(wm.baseUrl()));
    }

    private Map<String, Object> callPing(UpstreamHttpExecutor executor) {
        return executor.get(uri -> uri.path("/ping").build(), MAP, "ping");
    }

    @Test
    void returnsBodyOnSuccess() {
        wm.stubFor(get("/ping").willReturn(okJson("{\"ok\":true}")));

        assertThat(callPing(executor())).containsEntry("ok", true);
        wm.verify(1, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void retriesServerErrorThenSucceeds() {
        wm.stubFor(get("/ping").inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("recovered"));
        wm.stubFor(get("/ping").inScenario("flaky").whenScenarioStateIs("recovered")
                .willReturn(okJson("{\"ok\":true}")));

        assertThat(callPing(executor())).containsEntry("ok", true);
        wm.verify(2, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void retries429() {
        wm.stubFor(get("/ping").inScenario("throttled").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429)).willSetStateTo("ok"));
        wm.stubFor(get("/ping").inScenario("throttled").whenScenarioStateIs("ok")
                .willReturn(okJson("{\"ok\":true}")));

        assertThat(callPing(executor())).containsEntry("ok", true);
        wm.verify(2, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void throwsUpstreamExceptionWhenRetriesExhausted() {
        wm.stubFor(get("/ping").willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> callPing(executor()))
                .isExactlyInstanceOf(UpstreamException.class)
                .hasMessageContaining("500");
        wm.verify(3, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void doesNotRetryClientErrors() {
        wm.stubFor(get("/ping").willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(() -> callPing(executor()))
                .isExactlyInstanceOf(UpstreamException.class)
                .hasMessageContaining("404");
        wm.verify(1, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void doesNotRetryMalformedJson() {
        wm.stubFor(get("/ping").willReturn(okJson("{not json")));

        assertThatThrownBy(() -> callPing(executor())).isExactlyInstanceOf(UpstreamException.class);
        wm.verify(1, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void readTimeoutIsRetriedThenReportedAsTimeout() {
        wm.stubFor(get("/ping").willReturn(okJson("{}").withFixedDelay(500)));
        UpstreamHttpExecutor executor =
                TestUpstream.executor(TestUpstream.props(wm.baseUrl(), 5, Duration.ofMillis(100), 2));

        assertThatThrownBy(() -> callPing(executor)).isInstanceOf(UpstreamTimeoutException.class);
        wm.verify(2, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void connectionFailureIsReportedAsUpstreamException() {
        UpstreamHttpExecutor executor = TestUpstream.executor(TestUpstream.props("http://localhost:1"));

        assertThatThrownBy(() -> callPing(executor)).isInstanceOf(UpstreamException.class);
    }

    @Test
    void limitsConcurrentCalls() throws Exception {
        int delayMs = 200;
        wm.stubFor(get("/ping").willReturn(okJson("{}").withFixedDelay(delayMs)));
        UpstreamHttpExecutor executor =
                TestUpstream.executor(TestUpstream.props(wm.baseUrl(), 2, Duration.ofSeconds(2), 1));

        long start = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                futures.add(pool.submit(() -> callPing(executor)));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        // 6 calls, at most 2 at a time -> at least 3 sequential rounds of 200 ms.
        assertThat(elapsedMs).isGreaterThanOrEqualTo(3L * delayMs);
        wm.verify(6, getRequestedFor(urlPathEqualTo("/ping")));
    }

    @Test
    void throttlingLowersTheConcurrencyLimit() {
        wm.stubFor(get("/ping").inScenario("t").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429)).willSetStateTo("ok"));
        wm.stubFor(get("/ping").inScenario("t").whenScenarioStateIs("ok").willReturn(okJson("{}")));
        UpstreamHttpExecutor executor = TestUpstream.executor(TestUpstream.props(wm.baseUrl(),
                new UpstreamProperties.Concurrency(2, 8, 10), Duration.ofSeconds(1),
                new UpstreamProperties.Retry(3, Duration.ofMillis(10), Duration.ofMillis(50))));

        callPing(executor);

        assertThat(executor.currentConcurrencyLimit()).isEqualTo(4);
    }

    @Test
    void retryAfterSecondsIsHonored() {
        wm.stubFor(get("/ping").inScenario("ra").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")).willSetStateTo("ok"));
        wm.stubFor(get("/ping").inScenario("ra").whenScenarioStateIs("ok").willReturn(okJson("{}")));

        long start = System.nanoTime();
        callPing(executor());
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(elapsedMs).isGreaterThanOrEqualTo(950);
    }

    @Test
    void retryAfterIsCappedAtMaxBackoff() {
        wm.stubFor(get("/ping").inScenario("cap").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "120")).willSetStateTo("ok"));
        wm.stubFor(get("/ping").inScenario("cap").whenScenarioStateIs("ok").willReturn(okJson("{}")));
        UpstreamHttpExecutor executor = TestUpstream.executor(TestUpstream.props(wm.baseUrl(),
                new UpstreamProperties.Concurrency(1, 5, 10), Duration.ofSeconds(1),
                new UpstreamProperties.Retry(3, Duration.ofMillis(10), Duration.ofMillis(100))));

        long start = System.nanoTime();
        callPing(executor);

        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1_000);
    }

    @Test
    void parsesRetryAfterFormats() {
        Clock fixed = Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneOffset.UTC);
        UpstreamProperties props = TestUpstream.props(wm.baseUrl());
        UpstreamHttpExecutor executor = new UpstreamHttpExecutor(
                HttpClientConfig.createRestClient(RestClient.builder(), props), props, fixed);

        assertThat(executor.parseRetryAfter("3")).contains(Duration.ofSeconds(3));
        assertThat(executor.parseRetryAfter("Thu, 17 Dec 2026 10:00:05 GMT")).contains(Duration.ofSeconds(5));
        assertThat(executor.parseRetryAfter("Thu, 17 Dec 2026 09:59:00 GMT")).contains(Duration.ZERO);
        assertThat(executor.parseRetryAfter("-1")).isEmpty();
        assertThat(executor.parseRetryAfter("soon")).isEmpty();
        assertThat(executor.parseRetryAfter(null)).isEmpty();
    }

    @Test
    void exponentialBackoffGrowsWithJitterAndIsCapped() {
        UpstreamHttpExecutor executor = TestUpstream.executor(TestUpstream.props(wm.baseUrl(),
                new UpstreamProperties.Concurrency(1, 5, 10), Duration.ofSeconds(1),
                new UpstreamProperties.Retry(10, Duration.ofMillis(100), Duration.ofMillis(1000))));

        for (int i = 0; i < 50; i++) {
            assertThat(executor.exponentialWithJitter(2).toMillis()).isBetween(50L, 100L);
            assertThat(executor.exponentialWithJitter(3).toMillis()).isBetween(100L, 200L);
            assertThat(executor.exponentialWithJitter(4).toMillis()).isBetween(200L, 400L);
            assertThat(executor.exponentialWithJitter(9).toMillis()).isBetween(500L, 1000L);
            assertThat(executor.exponentialWithJitter(60).toMillis()).isBetween(500L, 1000L);
        }
    }
}
