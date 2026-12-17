package com.articlesdemo.client;

import static com.articlesdemo.client.AdaptiveConcurrencyLimiter.Outcome.OTHER_FAILURE;
import static com.articlesdemo.client.AdaptiveConcurrencyLimiter.Outcome.SUCCESS;
import static com.articlesdemo.client.AdaptiveConcurrencyLimiter.Outcome.THROTTLED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.articlesdemo.client.AdaptiveConcurrencyLimiter.Permit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class AdaptiveConcurrencyLimiterTest {

    private static void succeed(AdaptiveConcurrencyLimiter limiter, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            limiter.release(limiter.acquire(), SUCCESS);
        }
    }

    private static void throttleOnce(AdaptiveConcurrencyLimiter limiter) throws Exception {
        limiter.release(limiter.acquire(), THROTTLED);
    }

    @Test
    void startsAtMax() {
        assertThat(new AdaptiveConcurrencyLimiter(1, 8, 10).currentLimit()).isEqualTo(8);
    }

    @Test
    void halvesOnThrottleDownToMin() throws Exception {
        AdaptiveConcurrencyLimiter limiter = new AdaptiveConcurrencyLimiter(2, 16, 10);

        List<Integer> limits = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            throttleOnce(limiter);
            limits.add(limiter.currentLimit());
        }

        assertThat(limits).containsExactly(8, 4, 2, 2, 2);
    }

    @Test
    void burstOfThrottlesFromSameEpochHalvesOnlyOnce() throws Exception {
        AdaptiveConcurrencyLimiter limiter = new AdaptiveConcurrencyLimiter(1, 8, 10);
        List<Permit> inFlight = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            inFlight.add(limiter.acquire());
        }

        inFlight.forEach(p -> limiter.release(p, THROTTLED));

        assertThat(limiter.currentLimit()).isEqualTo(4);
        assertThat(limiter.inFlight()).isZero();
    }

    @Test
    void recoversByOneAfterConsecutiveSuccessesUpToMax() throws Exception {
        AdaptiveConcurrencyLimiter limiter = new AdaptiveConcurrencyLimiter(1, 4, 3);
        throttleOnce(limiter); // 4 -> 2

        succeed(limiter, 2);
        assertThat(limiter.currentLimit()).isEqualTo(2);
        succeed(limiter, 1);
        assertThat(limiter.currentLimit()).isEqualTo(3);
        succeed(limiter, 3);
        assertThat(limiter.currentLimit()).isEqualTo(4);
        succeed(limiter, 30);
        assertThat(limiter.currentLimit()).isEqualTo(4);
    }

    @Test
    void otherFailuresResetTheSuccessStreakButDoNotLowerTheLimit() throws Exception {
        AdaptiveConcurrencyLimiter limiter = new AdaptiveConcurrencyLimiter(1, 4, 3);
        throttleOnce(limiter); // 4 -> 2

        succeed(limiter, 2);
        limiter.release(limiter.acquire(), OTHER_FAILURE);
        succeed(limiter, 2);

        assertThat(limiter.currentLimit()).isEqualTo(2);
    }

    @Test
    void blocksAtLimitAndUnblocksOnRelease() throws Exception {
        AdaptiveConcurrencyLimiter limiter = new AdaptiveConcurrencyLimiter(1, 2, 10);
        Permit a = limiter.acquire();
        limiter.acquire();

        CompletableFuture<Permit> third = CompletableFuture.supplyAsync(() -> {
            try {
                return limiter.acquire();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });

        assertThatThrownBy(() -> third.get(150, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        limiter.release(a, SUCCESS);
        assertThat(third.get(1, TimeUnit.SECONDS)).isNotNull();
        assertThat(limiter.inFlight()).isEqualTo(2);
    }

    @Test
    void loweredLimitIsEnforcedForNewCalls() throws Exception {
        AdaptiveConcurrencyLimiter limiter = new AdaptiveConcurrencyLimiter(1, 4, 10);
        throttleOnce(limiter); // 4 -> 2
        limiter.acquire();
        limiter.acquire();

        Thread waiter = Thread.ofVirtual().start(() -> {
            try {
                limiter.acquire();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });

        assertThat(waiter.join(java.time.Duration.ofMillis(150))).as("third call must wait").isFalse();
        waiter.interrupt();
        assertThat(waiter.join(java.time.Duration.ofSeconds(1))).as("waiting is interruptible").isTrue();
        assertThat(limiter.inFlight()).isEqualTo(2);
    }

    @Test
    void rejectsInvalidBounds() {
        assertThatThrownBy(() -> new AdaptiveConcurrencyLimiter(0, 5, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdaptiveConcurrencyLimiter(6, 5, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdaptiveConcurrencyLimiter(1, 5, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
