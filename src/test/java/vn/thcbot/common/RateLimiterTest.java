package vn.thcbot.common;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    @Test
    void enforcesBurstAndRefillsOverTime() {
        AtomicLong clock = new AtomicLong(0L);
        RateLimiter limiter = new RateLimiter(1.0, 2.0, Duration.ofMinutes(5), clock::get);

        assertThat(limiter.tryAcquire(42L)).isTrue();
        assertThat(limiter.tryAcquire(42L)).isTrue();
        assertThat(limiter.tryAcquire(42L)).isFalse();
        assertThat(limiter.remainingSeconds(42L)).isEqualTo(1L);

        // Advance 1 second -> 1 token refilled
        clock.addAndGet(1_000_000_000L);
        assertThat(limiter.tryAcquire(42L)).isTrue();
        assertThat(limiter.tryAcquire(42L)).isFalse();
    }
}
