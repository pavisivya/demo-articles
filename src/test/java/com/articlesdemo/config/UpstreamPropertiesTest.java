package com.articlesdemo.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class UpstreamPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(UpstreamProperties.class)
    static class Config {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
            .withUserConfiguration(Config.class)
            .withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    void bindsDefaultsFromApplicationYml() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            UpstreamProperties props = ctx.getBean(UpstreamProperties.class);
            assertThat(props.baseUrl()).isEqualTo("https://jsonmock.hackerrank.com");
            assertThat(props.articleUsersPath()).isEqualTo("/api/article_users");
            assertThat(props.articlesPath()).isEqualTo("/api/articles");
            assertThat(props.maxConcurrency()).isEqualTo(5);
            assertThat(props.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
            assertThat(props.readTimeout()).isEqualTo(Duration.ofSeconds(5));
            assertThat(props.overallTimeout()).isEqualTo(Duration.ofSeconds(15));
            assertThat(props.retry().maxAttempts()).isEqualTo(3);
            assertThat(props.retry().backoff()).isEqualTo(Duration.ofMillis(200));
            assertThat(props.maxPages()).isEqualTo(100);
        });
    }

    @Test
    void environmentStyleOverrideWins() {
        runner.withPropertyValues("UPSTREAM_MAX_CONCURRENCY=12").run(ctx ->
                assertThat(ctx.getBean(UpstreamProperties.class).maxConcurrency()).isEqualTo(12));
    }

    @Test
    void rejectsInvalidMaxConcurrency() {
        runner.withPropertyValues("upstream.max-concurrency=0").run(ctx ->
                assertThat(ctx).hasFailed());
    }

    @Test
    void rejectsInvalidRetryAttempts() {
        runner.withPropertyValues("upstream.retry.max-attempts=0").run(ctx ->
                assertThat(ctx).hasFailed());
    }
}
