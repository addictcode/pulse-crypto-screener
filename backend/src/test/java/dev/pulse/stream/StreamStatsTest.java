package dev.pulse.stream;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StreamStatsTest {

    private static final long MINUTE = 60_000;

    @Test
    void recentIsTheLastFiveToTenMinutes() {
        StreamStats stats = new StreamStats(0);
        stats.sent(MINUTE, 4_000, 1_000);
        stats.sent(6 * MINUTE, 10, 1_000);

        assertThat(stats.recent(7 * MINUTE).maxDelayMs()).as("the slow one is still recent").isEqualTo(4_000);
        assertThat(stats.recent(7 * MINUTE).messages()).isEqualTo(2);

        stats.sent(11 * MINUTE, 30, 1_000);
        StreamStats.Recent later = stats.recent(12 * MINUTE);
        assertThat(later.maxDelayMs()).isEqualTo(30);
        assertThat(later.averageDelayMs()).isEqualTo(20);
    }

    @Test
    void anEmptyStreamIsZerosAndAQuietHourForgetsWhatWasBefore() {
        StreamStats stats = new StreamStats(0);
        assertThat(stats.recent(0)).isEqualTo(new StreamStats.Recent(1, 0, 0, 0, 0));

        stats.sent(1_000, 9_000, 500);
        assertThat(stats.recent(60 * MINUTE).maxDelayMs()).isZero();
    }
}
