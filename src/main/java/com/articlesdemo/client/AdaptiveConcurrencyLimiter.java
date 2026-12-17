package com.articlesdemo.client;

import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Caps in-flight upstream calls with a limit that adapts between {@code min} and {@code max}
 * (AIMD: additive increase, multiplicative decrease):
 * <ul>
 *   <li>starts at {@code max};</li>
 *   <li>on a throttled response (429) the limit is halved, but never below {@code min};</li>
 *   <li>after {@code recoverySuccesses} consecutive successes it grows by 1, never above {@code max}.</li>
 * </ul>
 * Each permit remembers the <em>epoch</em> in which it was acquired. Only a throttle from the current
 * epoch lowers the limit and starts a new epoch, so a burst of 429s from calls that were already in
 * flight halves the limit once instead of collapsing it to {@code min}.
 */
public class AdaptiveConcurrencyLimiter {

    private static final Logger log = LoggerFactory.getLogger(AdaptiveConcurrencyLimiter.class);

    public enum Outcome { SUCCESS, THROTTLED, OTHER_FAILURE }

    /** Handle for one acquired slot. Release it exactly once. */
    public record Permit(long epoch) {
    }

    private final int min;
    private final int max;
    private final int recoverySuccesses;

    private final ReentrantLock lock = new ReentrantLock(true);
    private final Condition slotFreed = lock.newCondition();
    private int limit;
    private int inFlight;
    private int successStreak;
    private long epoch;

    public AdaptiveConcurrencyLimiter(int min, int max, int recoverySuccesses) {
        if (min < 1 || max < min || recoverySuccesses < 1) {
            throw new IllegalArgumentException(
                    "Require 1 <= min <= max and recoverySuccesses >= 1, got min=%d max=%d recovery=%d"
                            .formatted(min, max, recoverySuccesses));
        }
        this.min = min;
        this.max = max;
        this.recoverySuccesses = recoverySuccesses;
        this.limit = max;
    }

    public Permit acquire() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (inFlight >= limit) {
                slotFreed.await();
            }
            inFlight++;
            return new Permit(epoch);
        } finally {
            lock.unlock();
        }
    }

    public void release(Permit permit, Outcome outcome) {
        lock.lock();
        try {
            inFlight--;
            switch (outcome) {
                case THROTTLED -> onThrottled(permit);
                case SUCCESS -> onSuccess();
                case OTHER_FAILURE -> successStreak = 0;
            }
            slotFreed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private void onThrottled(Permit permit) {
        successStreak = 0;
        if (permit.epoch() != epoch) {
            return; // this call started before the last decrease; already accounted for
        }
        epoch++;
        int previous = limit;
        limit = Math.max(min, limit / 2);
        if (limit != previous) {
            log.info("Upstream throttled (429): concurrency limit {} -> {}", previous, limit);
        }
    }

    private void onSuccess() {
        if (limit >= max) {
            successStreak = 0;
            return;
        }
        if (++successStreak >= recoverySuccesses) {
            successStreak = 0;
            limit++;
            log.info("Upstream recovered: concurrency limit {} -> {}", limit - 1, limit);
        }
    }

    public int currentLimit() {
        lock.lock();
        try {
            return limit;
        } finally {
            lock.unlock();
        }
    }

    public int inFlight() {
        lock.lock();
        try {
            return inFlight;
        } finally {
            lock.unlock();
        }
    }
}
