package com.articlesdemo.client;

import com.articlesdemo.config.UpstreamProperties;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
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
 *   <li>a global cap on in-flight calls ({@code upstream.max-concurrency}),</li>
 *   <li>retry with fixed backoff on I/O errors, timeouts, 5xx and 429,</li>
 *   <li>no retry on other 4xx or unreadable responses,</li>
 *   <li>mapping to {@link UpstreamException} / {@link UpstreamTimeoutException}.</li>
 * </ul>
 * The permit is held only while a request is in flight, not during backoff.
 */
@Component
public class UpstreamHttpExecutor {

    private static final Logger log = LoggerFactory.getLogger(UpstreamHttpExecutor.class);

    private final RestClient restClient;
    private final Semaphore permits;
    private final UpstreamProperties.Retry retry;

    public UpstreamHttpExecutor(RestClient upstreamRestClient, UpstreamProperties props) {
        this.restClient = upstreamRestClient;
        this.permits = new Semaphore(props.maxConcurrency(), true);
        this.retry = props.retry();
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
                sleep(what);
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

    private <T> T callOnce(Function<UriBuilder, URI> uri, ParameterizedTypeReference<T> type, String what) {
        acquire(what);
        long start = System.nanoTime();
        try {
            T body = restClient.get().uri(uri).retrieve().body(type);
            log.debug("Upstream call {} took {} ms", what, (System.nanoTime() - start) / 1_000_000);
            return body;
        } finally {
            permits.release();
        }
    }

    private void acquire(String what) {
        try {
            permits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("Interrupted while waiting to call upstream " + what, e);
        }
    }

    private void sleep(String what) {
        try {
            Thread.sleep(retry.backoff());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("Interrupted while retrying upstream " + what, e);
        }
    }

    private static boolean isRetryable(RuntimeException e) {
        if (e instanceof UpstreamException) {
            return false; // interrupted / cancelled
        }
        if (e instanceof HttpStatusCodeException http) {
            return http.getStatusCode().is5xxServerError()
                    || http.getStatusCode().value() == HttpStatus.TOO_MANY_REQUESTS.value();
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
