package dev.pulse.signal;

/**
 * How much further than in an ordinary hour of the same pair the price travels, on average, in the
 * hour after a signal, whichever way. Measured in research/oi-funding-2026-11.md, the later half of
 * the period (15 September to 30 October 2026, 150 pairs). An average: a few very lively hours pull
 * it up, and about half of the hours were no livelier than usual. The one place for these numbers;
 * the site has a copy in web/src/hour-after.ts, checked against this one through parity.json.
 */
public final class HourAfter {

    private HourAfter() {
    }

    /** @return null where the study found no difference (funding) or could not measure it (liquidations, walls) */
    public static Double times(SignalType type) {
        return switch (type) {
            case PUMP -> 1.8;
            case DUMP -> 1.6;
            case VOLUME -> 1.3;
            case OPEN_INTEREST -> 2.4;
            case FUNDING, LIQUIDATIONS, WALL -> null;
        };
    }
}
