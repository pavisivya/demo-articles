package com.articlesdemo.service;

import com.articlesdemo.client.UpstreamException;
import com.articlesdemo.client.UpstreamTimeoutException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.MDC;

/**
 * Runs subtasks on an executor with fail-fast semantics and a shared deadline.
 * <ul>
 *   <li>{@link #await} returns once the given subtasks finish, or throws as soon as <em>any</em>
 *       subtask in the scope fails, or when the deadline passes;</li>
 *   <li>{@link #close} interrupts every subtask that is still running.</li>
 * </ul>
 * A small stand-in for {@code StructuredTaskScope.ShutdownOnFailure}, which is still a preview API in Java 21.
 */
final class FailFastScope implements AutoCloseable {

    private final ExecutorService executor;
    private final long deadlineNanos;
    private final CompletableFuture<Void> firstFailure = new CompletableFuture<>();
    private final List<Future<?>> handles = new ArrayList<>();

    FailFastScope(ExecutorService executor, long deadlineNanos) {
        this.executor = executor;
        this.deadlineNanos = deadlineNanos;
    }

    <T> CompletableFuture<T> fork(Supplier<T> task) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Map<String, String> mdc = MDC.getCopyOfContextMap(); // keep the request ID in subtask logs
        handles.add(executor.submit(() -> {
            if (mdc != null) {
                MDC.setContextMap(mdc);
            }
            try {
                result.complete(task.get());
            } catch (Throwable t) {
                result.completeExceptionally(t);
                firstFailure.completeExceptionally(t);
            } finally {
                MDC.clear();
            }
        }));
        return result;
    }

    void await(Collection<? extends CompletableFuture<?>> tasks) {
        CompletableFuture<Void> all = CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new));
        long remaining = deadlineNanos - System.nanoTime();
        try {
            if (remaining <= 0) {
                throw new TimeoutException();
            }
            CompletableFuture.anyOf(all, firstFailure).get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new UpstreamTimeoutException("Overall upstream time budget exceeded", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("Interrupted while waiting for upstream calls", e);
        } catch (ExecutionException e) {
            throw unwrap(e.getCause());
        }
    }

    private static RuntimeException unwrap(Throwable cause) {
        if (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        return new UpstreamException("Upstream call failed", cause);
    }

    @Override
    public void close() {
        handles.forEach(handle -> handle.cancel(true));
    }
}
