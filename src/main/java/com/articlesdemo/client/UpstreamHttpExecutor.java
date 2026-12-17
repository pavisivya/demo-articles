package com.articlesdemo.client;

import com.articlesdemo.client.AdaptiveConcurrencyLimiter.Outcome;
import com.articlesdemo.client.AdaptiveConcurrencyLimiter.Permit;
import com.articlesdemo.config.UpstreamProperties;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;

/**
 * Runs GET calls against the upstream API with:
 * <ul>
 *   <li>an adaptive cap on in-flight calls ({@link AdaptiveConcurrencyLimiter}): lowered on 429, recovered
 *       on success, always within {@code upstream.concurrency.min..max};</li>
 *   <li>retry on I/O errors, timeouts, 5xx and 429; waits honor {@code Retry-After}, otherwise exponential
 *       backoff with jitter, always capped at {@code upstream.retry.max-backoff};</li>
 *   <li>no retry on other 4xx or unreadable responses;</li>
 *   <li>mapping to {@link UpstreamException} / {@link UpstreamTimeoutException}.</li>
 * </ul>
 * A permit is held only while a request is in flight, not during the retry wait.
 */
@Component
public class UpstreamHttpExecutor {

    private static final Logger log = LoggerFactory.getLogger(UpstreamHttpExecutor.class);

    private final RestClient restClient;
    private final AdaptiveConcurrencyLimiter limiter;
    private final UpstreamProperties.Retry retry;
    private final Clock clock;

    @Autowired
    public UpstreamHttpExecutor(RestClient upstreamRestClient, UpstreamProperties props) {
        this(upstreamRestClient, props, Clock.systemUTC());
    }

    UpstreamHttpExecutor(RestClient restClient, UpstreamProperties props, Clock clock) {
        this.restClient = restClient;
        UpstreamProperties.Concurrency c = props.concurrency();
        this.limiter = new AdaptiveConcurrencyLimiter(c.min(), c.max(), c.recoverySuccesses());
        this.retry = props.retry();
        this.clock = clock;
    }

    /**
     * @param uri  builds the request URI; values must be passed as URI template variables
     * @param type response body type
     * @param what short description for logs and error messages
     */
    public <T> T get(Function<UriBuilder, URI> uri, ParameterizedTypeReference<T> type, String what) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= retry.maxAttempts(); attempt++) {
            if (attempt > 1) {
                sleep(retryDelay(last, attempt), what);
            }
            try {
                return callOnce(uri, type, what);
            } catch (RuntimeException e) {
                last = e;
                if (!isRetryable(e)) {
                    break;
                }
                log.debug("Upstream call {} failed on attempt {}/{}: {}", what, attempt, retry.maxAttempts(),
                        e.toString());
            }
        }
        throw translate(last, what);
    }

    /** Current adaptive concurrency limit (for tests and diagnostics). */
    public int currentConcurrencyLimit() {
        return limiter.currentLimit();
    }

    private <T> T callOnce(Function<UriBuilder, URI> uri, ParameterizedTypeReference<T> type, String what) {
        Permit permit = acquire(what);
        Outcome outcome = Outcome.OTHER_FAILURE;
        long start = System.nanoTime();
        try {
            T body = restClient.get().uri(uri).retrieve().body(type);
            outcome = Outcome.SUCCESS;
            log.debug("Upstream call {} took {} ms", what, (System.nanoTime() - start) / 1_000_000);
            return body;
        } catch (HttpStatusCodeException e) {
            if (isThrottled(e)) {
                outcome = Outcome.THROTTLED;
            }
            throw e;
        } finally {
            limiter.release(permit, outcome);
        }
    }

    private Permit acquire(String what) {
        try {
            return limiter.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("Interrupted while waiting to call upstream " + what, e);
        }
    }

    private void sleep(Duration delay, String what) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("Interrupted while retrying upstream " + what, e);
        }
    }

    /** {@code Retry-After} if present (429/503), else exponential backoff with jitter; capped at max-backoff. */
    Duration retryDelay(RuntimeException failure, int attempt) {
        Duration delay = retryAfter(failure).orElseGet(() -> exponentialWithJitter(attempt));
        return min(delay, retry.maxBackoff());
    }

    /** Equal jitter: half the exponential delay is fixed, the other half random. */
    Duration exponentialWithJitter(int attempt) {
        long baseMs = retry.backoff().toMillis();
        long capMs = retry.maxBackoff().toMillis();
        int exponent = Math.min(Math.max(attempt - 2, 0), 30);
        long expMs = Math.min(capMs, baseMs << exponent);
        long half = expMs / 2;
        return Duration.ofMillis(half + ThreadLocalRandom.current().nextLong(expMs - half + 1));
    }

    private Optional<Duration> retryAfter(RuntimeException failure) {
        if (!(failure instanceof HttpStatusCodeException http)) {
            return Optional.empty();
        }
        int status = http.getStatusCode().value();
        if (status != HttpStatus.TOO_MANY_REQUESTS.value() && status != HttpStatus.SERVICE_UNAVAILABLE.value()) {
            return Optional.empty();
        }
        HttpHeaders headers = http.getResponseHeaders();
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        return parseRetryAfter(value);
    }

    /** Parses {@code Retry-After} as delta-seconds or an HTTP date; invalid values are ignored. */
    Optional<Duration> parseRetryAfter(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String v = value.trim();
        try {
            long seconds = Long.parseLong(v);
            return seconds < 0 ? Optional.empty() : Optional.of(Duration.ofSeconds(seconds));
        } catch (NumberFormatException ignored) {
            // not delta-seconds; try HTTP date
        }
        try {
            ZonedDateTime at = ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME);
            Duration until = Duration.between(clock.instant(), at.toInstant());
            return Optional.of(until.isNegative() ? Duration.ZERO : until);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static boolean isThrottled(HttpStatusCodeException e) {
        return e.getStatusCode().value() == HttpStatus.TOO_MANY_REQUESTS.value();
    }

    private static boolean isRetryable(RuntimeException e) {
        if (e instanceof UpstreamException) {
            return false; // interrupted / cancelled
        }
        if (e instanceof HttpStatusCodeException http) {
            return http.getStatusCode().is5xxServerError() || isThrottled(http);
        }
        return e instanceof ResourceAccessException && !isInterrupted(e);
    }

    private static UpstreamException translate(RuntimeException e, String what) {
        if (e instanceof UpstreamException upstream) {
            return upstream;
        }
        if (isTimeout(e)) {
            return new UpstreamTimeoutException("Upstream call timed out: " + what, e);
        }
        if (e instanceof HttpStatusCodeException http) {
            return new UpstreamException("Upstream call " + what + " returned " + http.getStatusCode().value(), e);
        }
        if (e instanceof RestClientException) {
            return new UpstreamException("Upstream call failed: " + what, e);
        }
        return new UpstreamException("Unexpected error calling upstream " + what, e);
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInterrupted(Throwable e) {
        if (Thread.currentThread().isInterrupted()) {
            return true;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof InterruptedException) {
                return true;
            }
        }
        return false;
    }
}
