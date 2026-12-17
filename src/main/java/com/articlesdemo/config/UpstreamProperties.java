package com.articlesdemo.config;

import jakarta.validation.Valid;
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
        @Min(1) int maxConcurrency,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        @NotNull Duration overallTimeout,
        @NotNull @Valid Retry retry,
        @Min(1) int maxPages) {

    public record Retry(@Min(1) int maxAttempts, @NotNull Duration backoff) {
    }
}
