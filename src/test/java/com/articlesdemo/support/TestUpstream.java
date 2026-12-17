package com.articlesdemo.support;

import com.articlesdemo.client.UpstreamHttpExecutor;
import com.articlesdemo.config.HttpClientConfig;
import com.articlesdemo.config.UpstreamProperties;
import java.time.Duration;
import org.springframework.web.client.RestClient;

/** Builds real upstream infrastructure pointed at a WireMock server, without a Spring context. */
public final class TestUpstream {

    private TestUpstream() {
    }

    public static UpstreamProperties props(String baseUrl) {
        return props(baseUrl, 5, Duration.ofSeconds(1), 3);
    }

    public static UpstreamProperties props(String baseUrl, int maxConcurrency, Duration readTimeout,
            int maxAttempts) {
        return new UpstreamProperties(baseUrl, "/api/article_users", "/api/articles", maxConcurrency,
                Duration.ofMillis(500), readTimeout, Duration.ofSeconds(5),
                new UpstreamProperties.Retry(maxAttempts, Duration.ofMillis(10)), 100);
    }

    public static UpstreamHttpExecutor executor(UpstreamProperties props) {
        return new UpstreamHttpExecutor(HttpClientConfig.createRestClient(RestClient.builder(), props), props);
    }
}
