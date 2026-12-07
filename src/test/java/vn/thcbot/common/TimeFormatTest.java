package vn.thcbot.common;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class TimeFormatTest {

    @Test
    void formatsDurationsAndParsesTimestamps() {
        assertThat(TimeFormat.formatDuration(90_000)).isEqualTo("01:30");
        assertThat(TimeFormat.formatDuration(3_661_000)).isEqualTo("1:01:01");
        assertThat(TimeFormat.formatDuration(Long.MAX_VALUE)).isEqualTo("LIVE");

        assertThat(TimeFormat.parseTimestampMillis("90")).contains(90_000L);
        assertThat(TimeFormat.parseTimestampMillis("1:30")).contains(90_000L);
        assertThat(TimeFormat.parseTimestampMillis("1:01:01")).contains(3_661_000L);
        assertThat(TimeFormat.parseTimestampMillis("bad")).isEmpty();
        assertThat(TimeFormat.parseTimestampMillis("1:99")).isEmpty();

        assertThat(TimeFormat.parseConfigDuration("30s")).isEqualTo(Duration.ofSeconds(30));
        assertThat(TimeFormat.parseConfigDuration("3m")).isEqualTo(Duration.ofMinutes(3));
        assertThat(TimeFormat.parseConfigDuration("6h")).isEqualTo(Duration.ofHours(6));
        assertThat(TimeFormat.parseConfigDuration("7d")).isEqualTo(Duration.ofDays(7));
    }
}
