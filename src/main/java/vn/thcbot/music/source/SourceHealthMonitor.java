package vn.thcbot.music.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.config.MusicConfig;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Circuit breaker protecting YouTube from repeated requests when IP/bot-detection blocks occur.
 */
public final class SourceHealthMonitor {
    private static final Logger log = LoggerFactory.getLogger(SourceHealthMonitor.class);

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    public record HealthSnapshot(
            State state,
            long successCount,
            long blockFailureCount,
            long otherFailureCount,
            Instant openUntil
    ) {
    }

    private final int failureThreshold;
    private final Duration window;
    private final Duration initialBackoff;
    private final Duration maxBackoff;
    private final Supplier<Instant> clock;
    private final Consumer<String> ownerAlertCallback;

    private final Deque<Instant> recentBlockFailures = new ArrayDeque<>();
    private State state = State.CLOSED;
    private Duration currentBackoff;
    private Instant openUntil = Instant.EPOCH;
    private boolean halfOpenProbeInFlight = false;

    private final AtomicLong successCount = new AtomicLong();
    private final AtomicLong blockFailureCount = new AtomicLong();
    private final AtomicLong otherFailureCount = new AtomicLong();

    public SourceHealthMonitor(MusicConfig.CircuitBreakerConfig cfg, Consumer<String> ownerAlertCallback) {
        this(cfg, Instant::now, ownerAlertCallback);
    }

    public SourceHealthMonitor(
            MusicConfig.CircuitBreakerConfig cfg,
            Supplier<Instant> clock,
            Consumer<String> ownerAlertCallback
    ) {
        this.failureThreshold = cfg.failureThreshold();
        this.window = cfg.window();
        this.initialBackoff = cfg.initialBackoff();
        this.maxBackoff = cfg.maxBackoff();
        this.currentBackoff = cfg.initialBackoff();
        this.clock = clock;
        this.ownerAlertCallback = ownerAlertCallback != null ? ownerAlertCallback : msg -> {};
    }

    public synchronized boolean allowRequest() {
        Instant now = clock.get();
        return switch (state) {
            case CLOSED -> true;
            case OPEN -> {
                if (!now.isBefore(openUntil)) {
                    state = State.HALF_OPEN;
                    halfOpenProbeInFlight = true;
                    log.info("YouTube circuit breaker chuyển sang HALF_OPEN để thử 1 request");
                    yield true;
                }
                yield false;
            }
            case HALF_OPEN -> {
                if (!halfOpenProbeInFlight) {
                    halfOpenProbeInFlight = true;
                    yield true;
                }
                yield false;
            }
        };
    }

    public synchronized void recordSuccess() {
        successCount.incrementAndGet();
        if (state != State.CLOSED) {
            log.info("YouTube circuit breaker phục hồi -> CLOSED");
        }
        state = State.CLOSED;
        halfOpenProbeInFlight = false;
        currentBackoff = initialBackoff;
        recentBlockFailures.clear();
        openUntil = Instant.EPOCH;
    }

    public synchronized void recordFailure(Throwable error) {
        if (!isBlockError(error)) {
            otherFailureCount.incrementAndGet();
            if (state == State.HALF_OPEN) {
                halfOpenProbeInFlight = false;
            }
            return;
        }

        blockFailureCount.incrementAndGet();
        Instant now = clock.get();

        if (state == State.HALF_OPEN) {
            halfOpenProbeInFlight = false;
            Duration doubled = currentBackoff.multipliedBy(2);
            currentBackoff = doubled.compareTo(maxBackoff) > 0 ? maxBackoff : doubled;
            openCircuit(now, "Request thử nghiệm HALF_OPEN thất bại");
            return;
        }

        recentBlockFailures.addLast(now);
        Instant cutoff = now.minus(window);
        while (!recentBlockFailures.isEmpty() && recentBlockFailures.peekFirst().isBefore(cutoff)) {
            recentBlockFailures.removeFirst();
        }

        if (state == State.CLOSED && recentBlockFailures.size() >= failureThreshold) {
            currentBackoff = initialBackoff;
            openCircuit(now, recentBlockFailures.size() + " lỗi chặn YouTube trong " + window.toSeconds() + "s");
        }
    }

    private void openCircuit(Instant now, String reason) {
        state = State.OPEN;
        openUntil = now.plus(currentBackoff);
        recentBlockFailures.clear();
        log.warn("YouTube circuit breaker OPEN ({}) trong {}", reason, currentBackoff);
        ownerAlertCallback.accept("⚠️ YouTube circuit breaker đã MỞ (" + reason + "). Tạm ngưng request YouTube đến " + openUntil);
    }

    public synchronized HealthSnapshot snapshot() {
        return new HealthSnapshot(
                state,
                successCount.get(),
                blockFailureCount.get(),
                otherFailureCount.get(),
                openUntil
        );
    }

    public static boolean isBlockError(Throwable error) {
        Throwable cur = error;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("429")
                        || lower.contains("too many requests")
                        || lower.contains("sign in to confirm")
                        || lower.contains("login_required")
                        || lower.contains("requires login")
                        || lower.contains("not a bot")
                        || lower.contains("403")
                        || lower.contains("all clients failed")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }
}
