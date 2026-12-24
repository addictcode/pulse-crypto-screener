package dev.pulse.market;

/**
 * How lively the whole market is: the size of the last hour's moves of all traded pairs over the
 * size of their usual hour's moves. 1 is an ordinary hour. It says how much prices move, never
 * where they go.
 *
 * @param times the last hour against a usual one
 * @param pairs how many pairs it is counted from
 */
public record Liveness(double times, Mood mood, int pairs) {

    /** The borders are the quarters of November 2026, first half; the second half agreed (research/liveness.md). */
    public static final double CALM_BELOW = 0.7;
    public static final double LIVELY_FROM = 1.15;
    /** A word stays until the number is this far past its border: it must not blink on the edge. */
    static final double STICKY = 0.05;
    /** A pair is waking up from here: its hour is twice its usual one. Six or seven of 150 pairs at a typical moment. */
    public static final double WAKING_FROM = 2.0;
    /** As for signals: below this a move of the price is one order. */
    static final double MIN_VOLUME = 5_000_000;
    static final int MIN_PAIRS = 20;

    public enum Mood { CALM, USUAL, LIVELY }

    /** @param previous the word shown until now, or null */
    static Mood mood(double times, Mood previous) {
        double calm = previous == Mood.CALM ? CALM_BELOW + STICKY : CALM_BELOW;
        double lively = previous == Mood.LIVELY ? LIVELY_FROM - STICKY : LIVELY_FROM;
        return times < calm ? Mood.CALM : times >= lively ? Mood.LIVELY : Mood.USUAL;
    }

    public static boolean waking(SymbolMetrics m) {
        return m.live() != null && m.live() >= WAKING_FROM && m.vol24h() >= MIN_VOLUME;
    }
}
