package dev.pulse.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalType;

class PaceTest {

    private static final long GAP = 900_000;
    private final Pace pace = new Pace(GAP);

    @Test
    void theFirstFewGoAtOnceAndTheRestGoTogether() {
        for (int i = 0; i < Pace.BURST; i++) {
            pace.add(1, signal(i), false);
            assertThat(pace.ready(i * 1_000L)).singleElement().satisfies(r -> assertThat(r.waited()).isFalse());
        }
        for (int i = 10; i < 30; i++) {
            pace.add(1, signal(i), false);
            assertThat(pace.ready(i * 1_000L)).isEmpty();
        }
        long free = (Pace.BURST - 1) * 1_000L + GAP;
        assertThat(pace.untilNext(30_000, 60_000_000)).isEqualTo(free - 30_000);

        List<Pace.Ready> ready = pace.ready(free);
        assertThat(ready).singleElement().satisfies(r -> {
            assertThat(r.waited()).isTrue();
            assertThat(r.signals()).as("nothing is lost").hasSize(20);
        });
        assertThat(pace.untilNext(free, 5)).as("nothing left to wait for").isEqualTo(5);
    }

    @Test
    void oneBusyChatDoesNotHoldAnother() {
        for (int i = 0; i <= Pace.BURST; i++) {
            pace.add(1, signal(i), false);
            pace.ready(i);
        }
        pace.add(2, signal(99), true);
        assertThat(pace.ready(100)).singleElement().satisfies(r -> {
            assertThat(r.chatId()).isEqualTo(2);
            assertThat(r.ru()).isTrue();
        });
    }

    @Test
    void aStormIsFourMessagesAnHour() {
        int first = 0;
        int second = 0;
        for (long now = 0; now < 2 * Pace.HOUR_MS; now += 5_000) {
            pace.add(1, signal((int) now), false);
            int sent = pace.ready(now).size();
            first += now < Pace.HOUR_MS ? sent : 0;
            second += now < Pace.HOUR_MS ? 0 : sent;
        }
        assertThat(first).as("four at once, then one in a quarter of an hour").isEqualTo(7);
        assertThat(second).isEqualTo(4);
    }

    @Test
    void aCalmMarketIsHeardAtOnce() {
        for (long now = 0; now < 10 * Pace.HOUR_MS; now += 20 * 60_000) {
            pace.add(1, signal(1), false);
            assertThat(pace.ready(now)).hasSize(1);
        }
    }

    @Test
    void withoutAGapNothingWaits() {
        Pace off = new Pace(0);
        for (int i = 0; i < 20; i++) {
            off.add(1, signal(i), false);
            assertThat(off.ready(1)).hasSize(1);
        }
    }

    @Test
    void aHeldDigestSaysHowManyThereWereAndWhereToTurnItDown() {
        List<Signal> shown = List.of(signal(1), signal(2));
        assertThat(TelegramFormat.digest(shown, 23, true, true)).contains("Сигналов: 23, последние 2", "Рынок бурный", "/signals");
        assertThat(TelegramFormat.digest(shown, 2, false, false)).contains("<b>2 signals</b>").doesNotContain("busy");
    }

    private static Signal signal(int id) {
        return new Signal((long) id, SignalType.PUMP, "WIFUSDT", 0, 1, 2.6, "WIF jumps " + id, "");
    }
}
