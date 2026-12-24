package dev.pulse.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class QuietHoursTest {

    @Test
    void aNightGoesOverMidnightByThePersonsClock() {
        QuietHours minsk = new QuietHours(23, 8, 180);
        assertThat(minsk.covers(Instant.parse("2026-12-24T19:59:59Z"))).as("22:59 there").isFalse();
        assertThat(minsk.covers(Instant.parse("2026-12-24T20:00:00Z"))).as("23:00 there").isTrue();
        assertThat(minsk.covers(Instant.parse("2026-12-25T04:59:59Z"))).as("07:59 there").isTrue();
        assertThat(minsk.covers(Instant.parse("2026-12-25T05:00:00Z"))).as("08:00 there").isFalse();
    }

    @Test
    void hoursWithinADayAndClocksBehindUtcWork() {
        QuietHours newYork = new QuietHours(9, 17, -300);
        assertThat(newYork.covers(Instant.parse("2026-12-24T14:00:00Z"))).isTrue();
        assertThat(newYork.covers(Instant.parse("2026-12-24T22:00:00Z"))).isFalse();
        assertThat(newYork.covers(Instant.parse("2026-12-24T02:00:00Z"))).as("21:00 the day before").isFalse();
    }

    @Test
    void anEmptyOrImpossibleSpanIsRefused() {
        assertThatThrownBy(() -> new QuietHours(8, 8, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuietHours(24, 8, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
