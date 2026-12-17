package com.articlesdemo.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Settings for the upstream jsonmock APIs. Every value is supplied through
 * {@code application.yml} placeholders so it can be overridden by environment variables.
 */
@Validated
@ConfigurationProperties("upstream")
public record UpstreamProperties(
        @NotBlank String baseUrl,
        @NotBlank String articleUsersPath,
        @NotBlank String articlesPath,
        @Min(1) int perPage,
        @NotNull @Valid Concurrency concurrency,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        @NotNull Duration overallTimeout,
        @NotNull @Valid Retry retry,
        @Min(1) int maxPages) {

    /**
     * Bounds for the adaptive limit on in-flight upstream calls, shared by all requests in this instance.
     * Starts at {@code max}, halves on 429 down to {@code min}, and grows by 1 after
     * {@code recoverySuccesses} consecutive successes.
     */
    public record Concurrency(@Min(1) int min, @Min(1) int max, @Min(1) int recoverySuccesses) {

        @AssertTrue(message = "upstream.concurrency.min must be <= upstream.concurrency.max")
        public boolean isMinNotAboveMax() {
            return min <= max;
        }
    }

    /**
     * Retry policy. Waits grow exponentially (with jitter) from {@code backoff} up to {@code maxBackoff};
     * a {@code Retry-After} header is honored, capped at {@code maxBackoff}.
     */
    public record Retry(@Min(1) int maxAttempts, @NotNull Duration backoff, @NotNull Duration maxBackoff) {

        @AssertTrue(message = "upstream.retry.backoff must be <= upstream.retry.max-backoff")
        public boolean isBackoffNotAboveMax() {
            return backoff == null || maxBackoff == null || backoff.compareTo(maxBackoff) <= 0;
        }
    }
}
