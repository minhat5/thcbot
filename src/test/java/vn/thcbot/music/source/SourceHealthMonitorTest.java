package vn.thcbot.music.source;

import org.junit.jupiter.api.Test;
import vn.thcbot.config.MusicConfig;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SourceHealthMonitorTest {

    @Test
    void opensOnThresholdIgnoresNonBlockErrorsAndDoublesBackoff() {
        MusicConfig.CircuitBreakerConfig cfg = new MusicConfig.CircuitBreakerConfig(
                5, Duration.ofMinutes(2), Duration.ofMinutes(5), Duration.ofHours(2));
        AtomicReference<Instant> clock = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        AtomicInteger alerts = new AtomicInteger();

        SourceHealthMonitor monitor = new SourceHealthMonitor(cfg, clock::get, msg -> alerts.incrementAndGet());

        // Non-block errors must not open circuit
        for (int i = 0; i < 10; i++) {
            monitor.recordFailure(new RuntimeException("Video unavailable"));
        }
        assertThat(monitor.snapshot().state()).isEqualTo(SourceHealthMonitor.State.CLOSED);
        assertThat(monitor.allowRequest()).isTrue();

        // 5 block errors open the circuit
        for (int i = 0; i < 5; i++) {
            monitor.recordFailure(new RuntimeException("HTTP 429 Too Many Requests"));
        }
        assertThat(monitor.snapshot().state()).isEqualTo(SourceHealthMonitor.State.OPEN);
        assertThat(monitor.allowRequest()).isFalse();
        assertThat(alerts.get()).isEqualTo(1);

        // Advance 5 minutes -> HALF_OPEN allows 1 probe
        clock.set(clock.get().plus(Duration.ofMinutes(5)));
        assertThat(monitor.allowRequest()).isTrue();
        assertThat(monitor.snapshot().state()).isEqualTo(SourceHealthMonitor.State.HALF_OPEN);
        assertThat(monitor.allowRequest()).isFalse();

        // Probe fails -> OPEN with doubled backoff (10 minutes)
        monitor.recordFailure(new RuntimeException("Sign in to confirm you're not a bot"));
        assertThat(monitor.snapshot().state()).isEqualTo(SourceHealthMonitor.State.OPEN);
        clock.set(clock.get().plus(Duration.ofMinutes(6)));
        assertThat(monitor.allowRequest()).isFalse();

        clock.set(clock.get().plus(Duration.ofMinutes(5)));
        assertThat(monitor.allowRequest()).isTrue();
        monitor.recordSuccess();
        assertThat(monitor.snapshot().state()).isEqualTo(SourceHealthMonitor.State.CLOSED);

        assertThat(SourceHealthMonitor.isBlockError(new RuntimeException("This video requires login."))).isTrue();
    }
}
