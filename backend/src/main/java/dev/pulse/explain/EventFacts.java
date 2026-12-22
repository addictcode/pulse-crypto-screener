package dev.pulse.explain;

import java.util.List;
import java.util.Locale;

import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalType;
import dev.pulse.signal.Text;

/**
 * Everything there is to say about an event, and nothing else. The rules write from it, the model
 * is given only this, and {@link ExplanationCheck} holds the model's words against it.
 *
 * @param sameKindWeek how many signals of this kind the pair had in the seven days before
 * @param weekWatched  whether Pulse was on all that week; if not, the count says nothing and is not told
 */
record EventFacts(Signal signal, int sameKindWeek, boolean weekWatched) {

    static final long WEEK_MS = 7 * 24 * 3_600_000L;

    /** @param history the pair's signals, in any order; the event itself may be among them */
    static EventFacts of(Signal signal, List<Signal> history, boolean weekWatched) {
        int same = (int) history.stream()
                .filter(s -> s.type() == signal.type() && s.time() < signal.time() && s.time() >= signal.time() - WEEK_MS)
                .count();
        return new EventFacts(signal, same, weekWatched);
    }

    String coin() {
        return Text.base(signal.symbol());
    }

    /** One fact a line. The names say the unit and the window, so no number stands without a meaning. */
    String forModel() {
        StringBuilder text = new StringBuilder();
        line(text, "coin", coin());
        line(text, "market", "Binance USDT perpetual futures");
        line(text, "event", kind(signal.type(), signal.direction()));
        line(text, "headline", signal.title());
        line(text, "context", signal.detail());
        if (weekWatched) {
            line(text, "same_kind_events_in_previous_7_days", String.valueOf(sameKindWeek));
        }
        outcome(text, "price_change_5_minutes_after", signal.ret5m());
        outcome(text, "price_change_15_minutes_after", signal.ret15m());
        outcome(text, "price_change_1_hour_after", signal.ret1h());
        return text.toString();
    }

    private static String kind(SignalType type, int direction) {
        return switch (type) {
            case PUMP -> "fast price rise";
            case DUMP -> "fast price fall";
            case VOLUME -> "burst of trading volume";
            case OPEN_INTEREST -> direction < 0 ? "positions closed quickly (open interest fell)" : "positions opened quickly (open interest rose)";
            case FUNDING -> direction < 0 ? "funding far below zero, shorts pay longs" : "funding far above zero, longs pay shorts";
            case LIQUIDATIONS -> direction < 0 ? "long positions closed by force (forced selling)" : "short positions closed by force (forced buying)";
            case WALL -> direction < 0 ? "price near a large sell order" : "price near a large buy order";
        };
    }

    private static void outcome(StringBuilder text, String name, Double change) {
        if (change != null) {
            line(text, name, String.format(Locale.ROOT, "%+.2f%%", change));
        }
    }

    private static void line(StringBuilder text, String name, String value) {
        text.append(name).append(": ").append(value).append('\n');
    }
}
