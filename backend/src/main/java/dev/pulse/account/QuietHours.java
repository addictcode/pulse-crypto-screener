package dev.pulse.account;

import java.time.Instant;

/**
 * Hours of the person's own day in which signals are not sent.
 *
 * @param from          the first quiet hour, 0-23
 * @param to            the hour signals start again, 0-23, not equal to {@code from}
 * @param offsetMinutes how far the person's clock is ahead of UTC
 */
public record QuietHours(int from, int to, int offsetMinutes) {

    public QuietHours {
        if (from < 0 || from > 23 || to < 0 || to > 23 || from == to || Math.abs(offsetMinutes) > 14 * 60) {
            throw new IllegalArgumentException("not hours of a day: " + from + "-" + to + " at " + offsetMinutes);
        }
    }

    public boolean covers(Instant at) {
        int hour = (int) (Math.floorMod(at.getEpochSecond() / 60 + offsetMinutes, 1440L) / 60);
        return from < to ? hour >= from && hour < to : hour >= from || hour < to;
    }
}
