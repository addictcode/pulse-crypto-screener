package dev.pulse.stream;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * How the stream is doing, for the owner ({@code /actuator/pulse}): numbers only, nothing about who
 * is watching. The delay is from a message being ready to its last byte handed to the network, so
 * it grows when the server or its upload cannot keep up.
 */
public final class StreamStats {

    static final long WINDOW_MS = 5 * 60_000;

    /** @param sinceMs how long the numbers below have been gathered: five to ten minutes */
    public record Recent(long sinceMs, long messages, long averageDelayMs, long maxDelayMs, long kilobytesPerSecond) {
    }

    private static final class Window {
        private final long from;
        private long messages;
        private long delay;
        private long max;
        private long chars;

        Window(long from) {
            this.from = from;
        }
    }

    private final AtomicInteger peak = new AtomicInteger();
    private final LongAdder refused = new LongAdder();
    private final LongAdder tooSlow = new LongAdder();
    private Window current;
    private Window previous;

    StreamStats(long now) {
        current = new Window(now);
        previous = current;
    }

    void watching(int clients) {
        peak.accumulateAndGet(clients, Math::max);
    }

    void refused() {
        refused.increment();
    }

    void tooSlow() {
        tooSlow.increment();
    }

    synchronized void sent(long now, long delayMs, int chars) {
        roll(now);
        current.messages++;
        current.delay += delayMs;
        current.max = Math.max(current.max, delayMs);
        current.chars += chars;
    }

    synchronized Recent recent(long now) {
        roll(now);
        boolean one = previous == current;
        long since = Math.max(1, now - previous.from);
        long messages = current.messages + (one ? 0 : previous.messages);
        long delay = current.delay + (one ? 0 : previous.delay);
        long chars = current.chars + (one ? 0 : previous.chars);
        return new Recent(since, messages, messages == 0 ? 0 : delay / messages, Math.max(current.max, previous.max), chars / since);
    }

    /** Two windows at a time: a fresh one alone would say "all is well" right after it opened. */
    private void roll(long now) {
        if (now - current.from >= WINDOW_MS) {
            // after a quiet spell the old window is not recent either
            previous = now - current.from >= 2 * WINDOW_MS ? new Window(now - WINDOW_MS) : current;
            current = new Window(now);
        }
    }

    int peakClients() {
        return peak.get();
    }

    long refusedClients() {
        return refused.sum();
    }

    long droppedClients() {
        return tooSlow.sum();
    }
}
