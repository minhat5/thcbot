package vn.thcbot.common;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Thread-safe token bucket rate limiter supporting both global and per-key buckets.
 */
public final class RateLimiter {
    private final double refillPerNano;
    private final double capacity;
    private final LongSupplier nanoClock;
    private final Bucket globalBucket;
    private final Cache<Long, Bucket> keyedBuckets;

    public RateLimiter(double permitsPerSecond, double burstCapacity) {
        this(permitsPerSecond, burstCapacity, Duration.ofMinutes(15), System::nanoTime);
    }

    public RateLimiter(double permitsPerSecond, double burstCapacity, Duration keyIdleTtl, LongSupplier nanoClock) {
        if (permitsPerSecond <= 0) {
            throw new IllegalArgumentException("permitsPerSecond must be > 0");
        }
        if (burstCapacity < 1) {
            throw new IllegalArgumentException("burstCapacity must be >= 1");
        }
        this.refillPerNano = permitsPerSecond / 1_000_000_000.0;
        this.capacity = burstCapacity;
        this.nanoClock = nanoClock;
        this.globalBucket = new Bucket(burstCapacity, nanoClock.getAsLong());
        this.keyedBuckets = Caffeine.newBuilder()
                .expireAfterAccess(keyIdleTtl.toMillis(), TimeUnit.MILLISECONDS)
                .maximumSize(50_000)
                .build();
    }

    /**
     * Attempts to consume one permit from the global bucket.
     */
    public boolean tryAcquire() {
        return globalBucket.tryConsume(1.0);
    }

    /**
     * Attempts to consume one permit for the specified key (e.g. user ID).
     */
    public boolean tryAcquire(long key) {
        Bucket bucket = keyedBuckets.get(key, k -> new Bucket(capacity, nanoClock.getAsLong()));
        return bucket.tryConsume(1.0);
    }

    /**
     * Returns remaining seconds (rounded up) until the keyed bucket has at least 1 permit.
     */
    public long remainingSeconds(long key) {
        Bucket bucket = keyedBuckets.getIfPresent(key);
        if (bucket == null) {
            return 0;
        }
        long nanos = bucket.nanosUntilAvailable(1.0);
        if (nanos <= 0) {
            return 0;
        }
        return Math.max(1, (long) Math.ceil(nanos / 1_000_000_000.0));
    }

    private final class Bucket {
        private double tokens;
        private long lastRefillNano;

        private Bucket(double initialTokens, long nowNano) {
            this.tokens = initialTokens;
            this.lastRefillNano = nowNano;
        }

        synchronized boolean tryConsume(double permits) {
            refill();
            if (tokens >= permits) {
                tokens -= permits;
                return true;
            }
            return false;
        }

        synchronized long nanosUntilAvailable(double permits) {
            refill();
            if (tokens >= permits) {
                return 0;
            }
            double deficit = permits - tokens;
            return (long) Math.ceil(deficit / refillPerNano);
        }

        private void refill() {
            long now = nanoClock.getAsLong();
            long elapsed = now - lastRefillNano;
            if (elapsed > 0) {
                tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
                lastRefillNano = now;
            }
        }
    }
}
