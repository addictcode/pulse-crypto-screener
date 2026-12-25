package dev.pulse.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class LivenessTest {

    private static final long MINUTE = 60_000;
    private static final long NOW = 2_000 * 5 * MINUTE;

    /** A price that goes 1% up and back every hour: an hour's move is about 1% whichever hour is taken. */
    private static double wave(long time) {
        long step = time / (5 * MINUTE);
        return step / 12 % 2 == 0 ? 100 : 101;
    }

    private static List<Candle> day(int bars) {
        List<Candle> out = new ArrayList<>();
        for (int k = bars; k >= 1; k--) {
            long open = NOW - k * 5 * MINUTE;
            double p = wave(open + 5 * MINUTE);
            out.add(new Candle(open, p, p, p, p, 1, true));
        }
        return out;
    }

    /** The last hour minute by minute: flat at {@code from}, then at {@code to} in the last minute. */
    private static List<Candle> hour(double from, double to) {
        List<Candle> out = new ArrayList<>();
        for (int k = 60; k >= 1; k--) {
            double p = k == 1 ? to : from;
            out.add(new Candle(NOW - k * MINUTE, from, p, p, p, 1, true));
        }
        return out;
    }

    private static MarketStore market(int pairs, double to) {
        MarketStore store = new MarketStore();
        List<Instrument> listed = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            listed.add(new Instrument("C" + i + "USDT", "C" + i, "USDT"));
        }
        store.onInstruments(listed);
        for (Instrument i : listed) {
            store.onCandleHistory(i.symbol(), hour(100, to));
            store.onDayHistory(i.symbol(), day(313));
            store.onTicker(new TickerUpdate(i.symbol(), to, 100, 110, 90, 50_000_000, NOW));
        }
        return store;
    }

    @Test
    void theLastHourIsComparedWithTheUsualOneWhicheverWayItWent() {
        assertThat(market(1, 103).metrics("C0USDT", NOW).orElseThrow().live()).isCloseTo(3.0, within(0.11));
        assertThat(market(1, 97).metrics("C0USDT", NOW).orElseThrow().live()).isCloseTo(3.0, within(0.11));
    }

    @Test
    void theHourBeingJudgedIsNotPartOfWhatIsUsual() {
        double[] closes = new double[HourMoves.KEPT];
        for (int i = 0; i < closes.length; i++) {
            closes[i] = i / 12 % 2 == 0 ? 100 : 101;
        }
        Double before = MetricsCalculator.usualHourMove(closes);
        Arrays.fill(closes, closes.length - 12, closes.length, 500);

        assertThat(MetricsCalculator.usualHourMove(closes)).isEqualTo(before);
    }

    @Test
    void withoutHalfADayThereIsNoAnswer() {
        SymbolState state = new SymbolState("WIFUSDT");
        state.applyCandleHistory(hour(100, 103));
        assertThat(state.toMetrics(NOW).live()).isNull();

        state.applyDayHistory(day(120));
        assertThat(state.toMetrics(NOW).live()).as("nine hours of moves").isNull();

        state.applyDayHistory(day(313));
        assertThat(state.toMetrics(NOW).live()).as("the rest of the day filled in under it").isNotNull();
    }

    @Test
    void aPriceThatNeverMovedHasNoUsualHour() {
        double[] flat = new double[HourMoves.KEPT];
        Arrays.fill(flat, 1.0);
        assertThat(MetricsCalculator.usualHourMove(flat)).isNull();
    }

    @Test
    void theStreamKeepsTheDayGoingWithoutHistory() {
        SymbolState state = new SymbolState("WIFUSDT");
        for (int m = 0; m < 30 * 60; m++) {
            double p = m / 60 % 2 == 0 ? 100 : 101;
            state.applyCandle(new Candle(m * MINUTE, p, p, p, p, 1, false));
        }
        assertThat(state.toMetrics(30 * 60 * MINUTE).live()).isNotNull();
    }

    @Test
    void theMarketIsTheSumOfItsPairs() {
        Liveness lively = market(30, 103).liveness().orElseThrow();
        assertThat(lively.times()).isCloseTo(3.0, within(0.11));
        assertThat(lively.mood()).isEqualTo(Liveness.Mood.LIVELY);
        assertThat(lively.pairs()).isEqualTo(30);

        assertThat(market(30, 100.1).liveness().orElseThrow().mood()).isEqualTo(Liveness.Mood.CALM);
        assertThat(market(5, 103).liveness()).as("too few pairs to speak for the market").isEmpty();
    }

    @Test
    void theWordDoesNotBlinkOnTheBorder() {
        assertThat(Liveness.mood(1.12, Liveness.Mood.USUAL)).isEqualTo(Liveness.Mood.USUAL);
        assertThat(Liveness.mood(1.12, Liveness.Mood.LIVELY)).isEqualTo(Liveness.Mood.LIVELY);
        assertThat(Liveness.mood(0.72, Liveness.Mood.CALM)).isEqualTo(Liveness.Mood.CALM);
        assertThat(Liveness.mood(0.72, null)).isEqualTo(Liveness.Mood.USUAL);
    }
}
