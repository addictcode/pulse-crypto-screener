package dev.pulse.market;

import java.util.Arrays;
import java.util.List;

/**
 * A little over a day of one pair's closes, one per five minutes: enough to know how far its price
 * usually travels in an hour. A fixed ring of 313 numbers, so 530 pairs take under 3 MB however
 * long the server runs. Not thread safe: {@link SymbolState} calls it under its own lock.
 */
final class HourMoves {

    static final long STEP_MS = MetricsCalculator.BUCKET_MINUTES * MetricsCalculator.MINUTE_MS;
    /** The day of hour moves, the hour the first of them began in, and the last hour, which is being judged. */
    static final int KEPT = MetricsCalculator.USUAL_WINDOW + 2 * MetricsCalculator.HOUR_STEPS + 1;

    private final long[] times = new long[KEPT];
    private final double[] closes = new double[KEPT];
    private long newest = -1;
    private long usualAt = -1;
    private Double usual;

    /** A one-minute candle, streamed or from history: only the last minute of each five is kept. */
    void minute(Candle c) {
        long end = c.openTime() + MetricsCalculator.MINUTE_MS;
        if (end % STEP_MS == 0) {
            put(end / STEP_MS, c.close());
        }
    }

    /** Five-minute candles of the day before; what the stream has delivered meanwhile stays. */
    void day(List<Candle> bars) {
        for (Candle c : bars) {
            long step = c.openTime() / STEP_MS + 1;
            if (c.closed() && times[slot(step)] != step) {
                put(step, c.close());
            }
        }
        usualAt = -1;
    }

    private void put(long step, double close) {
        if (step <= newest - KEPT || close <= 0) {
            return;
        }
        times[slot(step)] = step;
        closes[slot(step)] = close;
        newest = Math.max(newest, step);
        if (step <= newest - MetricsCalculator.HOUR_STEPS) {
            usualAt = -1; // history filled in under the last hour
        }
    }

    /** The average size of an hour's move, in percent; null until half a day is known. Counted once per five minutes. */
    Double usual() {
        if (usualAt != newest) {
            double[] line = new double[KEPT];
            Arrays.fill(line, Double.NaN);
            for (int i = 0; i < KEPT; i++) {
                long step = newest - KEPT + 1 + i;
                if (step > 0 && times[slot(step)] == step) {
                    line[i] = closes[slot(step)];
                }
            }
            usual = MetricsCalculator.usualHourMove(line);
            usualAt = newest;
        }
        return usual;
    }

    private static int slot(long step) {
        return (int) (step % KEPT);
    }
}
