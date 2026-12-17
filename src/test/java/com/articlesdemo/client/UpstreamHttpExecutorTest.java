package com.articlesdemo.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.articlesdemo.support.TestUpstream;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.core.ParameterizedTypeReference;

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
}
