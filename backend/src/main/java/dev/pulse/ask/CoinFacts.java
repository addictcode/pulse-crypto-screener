package dev.pulse.ask;

import java.util.List;
import java.util.Locale;

import dev.pulse.depth.BookSide;
import dev.pulse.depth.Wall;
import dev.pulse.explain.Explanation;
import dev.pulse.market.SymbolMetrics;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalType;
import dev.pulse.signal.Text;

/**
 * Everything Pulse knows about a coin at the moment of a question. The rules answer from it, and
 * the model is given {@link #forModel} and nothing else.
 *
 * @param signals the coin's latest events, newest first
 * @param told    the newest of them in plain words, or null when there is none within a day
 * @param longs   USD of bets on a rise closed by force in the last five minutes
 * @param shorts  the same for bets on a fall
 */
record CoinFacts(SymbolMetrics m, List<Signal> signals, Explanation told, List<Wall> walls, double longs, double shorts, long now) {

    static final long DAY_MS = 24 * 3_600_000L;
    private static final long WALL_FRESH_MS = 10 * 60_000L;
    private static final long HOUR_MS = 3_600_000L;

    String coin() {
        return Text.base(m.symbol());
    }

    Signal event() {
        return latest(signals, now);
    }

    /** The latest event of the last day, or null. An order seen a while ago may be gone: that is not news any more. */
    static Signal latest(List<Signal> signals, long now) {
        return signals.stream().filter(s -> now - s.time() <= (s.type() == SignalType.WALL ? WALL_FRESH_MS : DAY_MS)).findFirst().orElse(null);
    }

    /** Events the hour after which is known, whatever it brought. */
    List<Signal> measured() {
        return signals.stream().filter(s -> s.ret1h() != null).limit(5).toList();
    }

    Wall nearest(BookSide side) {
        return walls.stream().filter(w -> w.side() == side)
                .min((a, b) -> Double.compare(Math.abs(a.distance()), Math.abs(b.distance()))).orElse(null);
    }

    /** One fact a line; the name says the unit and the window, so no number stands without a meaning. */
    String forModel() {
        StringBuilder text = new StringBuilder();
        line(text, "coin", coin());
        line(text, "market", "Binance USDT perpetual futures");
        line(text, "price", Text.price(m.price()));
        percent(text, "price_change_last_5_minutes", m.ch5m(), 2);
        percent(text, "price_change_last_15_minutes", m.ch15m(), 2);
        percent(text, "price_change_last_1_hour", m.ch1h(), 2);
        percent(text, "price_change_last_24_hours", m.ch24h(), 2);
        if (m.high24h() != null && m.low24h() != null) {
            line(text, "highest_price_24_hours", Text.price(m.high24h()));
            line(text, "lowest_price_24_hours", Text.price(m.low24h()));
        }
        line(text, "traded_24_hours", Text.usd(m.vol24h()));
        if (m.surge() != null) {
            line(text, "trading_pace_last_5_minutes_against_last_hour", Text.num(m.surge(), 1) + " times");
        }
        if (m.oi() != null) {
            line(text, "open_interest_sum_of_open_positions", Text.usd(m.oi()));
        }
        percent(text, "open_interest_change_last_15_minutes", m.oiCh15m(), 1);
        percent(text, "funding_rate_positive_means_longs_pay_shorts", m.funding(), 4);
        line(text, "longs_liquidated_last_5_minutes", Text.usd(longs));
        line(text, "shorts_liquidated_last_5_minutes", Text.usd(shorts));
        for (Wall wall : walls.stream().limit(4).toList()) {
            line(text, wall.side() == BookSide.BID ? "large_buy_order_in_the_book" : "large_sell_order_in_the_book",
                    Text.usd(wall.size()) + " at " + Text.price(wall.price()) + ", " + Text.num(Math.abs(wall.distance()), 2) + "% from the price");
        }
        int shown = 0;
        for (Signal s : signals) {
            if (now - s.time() > DAY_MS || shown++ == 6) {
                break;
            }
            line(text, "event_" + ago(s.time()), s.title() + (s.ret1h() == null ? "" : ", price change in the hour after it " + pct(s.ret1h(), 2)));
        }
        if (shown == 0) {
            line(text, "sharp_events_last_24_hours", "none seen");
        }
        return text.toString();
    }

    private String ago(long time) {
        long minutes = Math.max(0, now - time) / 60_000;
        return now - time < HOUR_MS ? minutes + "_minutes_ago" : minutes / 60 + "_hours_ago";
    }

    private static void percent(StringBuilder text, String name, Double value, int digits) {
        if (value != null) {
            line(text, name, pct(value, digits));
        }
    }

    private static String pct(double value, int digits) {
        return String.format(Locale.ROOT, "%+." + digits + "f%%", value);
    }

    private static void line(StringBuilder text, String name, String value) {
        text.append(name).append(": ").append(value).append('\n');
    }
}
