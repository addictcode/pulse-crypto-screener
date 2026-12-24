package dev.pulse.telegram;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.pulse.ask.Answer;
import dev.pulse.ask.Odds;
import dev.pulse.alert.AlertFired;
import dev.pulse.alert.PriceAlert;
import dev.pulse.setup.SetupTrade;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalTextRu;
import dev.pulse.signal.Text;

/**
 * Telegram HTML for signals. Titles carry the news, the second line the context,
 * a quiet footer says what kind of signal it was and when.
 */
final class TelegramFormat {

    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);

    private TelegramFormat() {
    }

    static String signal(Signal s) {
        return "<b>" + escape(s.title()) + "</b>\n"
                + escape(s.detail()) + "\n"
                + "<i>" + s.type().label() + ", " + CLOCK.format(Instant.ofEpochMilli(s.time())) + " UTC</i>";
    }

    /**
     * In Russian the headline is rebuilt from the signal's fields (SignalTextRu); the context line
     * exists only in English, so the Russian message goes without it, as on the site.
     */
    static String signal(Signal s, boolean ru) {
        if (!ru) {
            return signal(s);
        }
        return "<b>" + escape(SignalTextRu.title(s)) + "</b>\n"
                + "<i>" + Presets.labelRu(s.type()) + ", " + CLOCK.format(Instant.ofEpochMilli(s.time())) + " UTC</i>";
    }

    /** An answer to a question: the line that matters, the words, the numbers, then what to ask next. */
    static String answer(Answer a, boolean ru) {
        StringBuilder text = new StringBuilder("<b>").append(escape(a.title())).append("</b>\n");
        a.text().forEach(line -> text.append('\n').append(escape(line)).append('\n'));
        if (!a.figures().isEmpty()) {
            text.append('\n');
            a.figures().forEach(f -> text.append(escape(f.label())).append(": <b>").append(escape(f.value())).append("</b>")
                    .append(f.note().isEmpty() ? "" : ", " + escape(f.note())).append('\n'));
        }
        if (!a.coins().isEmpty()) {
            text.append('\n');
            a.coins().forEach(c -> text.append("<b>").append(escape(Text.base(c.symbol()))).append("</b>  ").append(escape(c.change()))
                    .append("  ").append(escape(c.price())).append('\n'));
        }
        if (a.odds() != null) {
            text.append('\n').append(odds(a.odds(), ru)).append('\n');
        }
        if (!a.next().isEmpty()) {
            text.append('\n').append(ru ? "Можно спросить ещё:" : "You could also ask:").append('\n');
            a.next().stream().limit(2).forEach(q -> text.append("<code>").append(escape(q)).append("</code>\n"));
        }
        return text.append("\n<i>").append(a.ai() ? ru ? "Текст написал ИИ по этим числам. " : "Worded by AI from these numbers. " : "")
                .append(ru ? "Не финансовый совет." : "Not financial advice.").append("</i>").toString();
    }

    private static String odds(Odds o, boolean ru) {
        String events = String.format(java.util.Locale.US, "%,d", o.events());
        String en = switch (o.kind()) {
            case DUMP -> "sharp falls";
            case VOLUME -> "bursts of trading";
            default -> "sharp rises";
        };
        String rus = switch (o.kind()) {
            case DUMP -> "резких падений";
            case VOLUME -> "всплесков торгов";
            default -> "резких ростов";
        };
        return ru ? "Из " + events.replace(',', ' ') + " " + rus + " цена через час ушла дальше туда же в " + o.same() + " случаях из 100."
                : "Of " + events + " " + en + ", the price had gone further the same way an hour later in " + o.same() + " of 100.";
    }

    /** Several signals at once, e.g. during a market-wide move, as one message. */
    static String digest(List<Signal> signals) {
        return digest(signals, false);
    }

    static String digest(List<Signal> signals, boolean ru) {
        return digest(signals, signals.size(), false, ru);
    }

    /**
     * @param shown  the signals to list
     * @param all    how many there were; more than listed is said in the headline
     * @param waited they were held back because the market is busy: say so, and where to turn it down
     */
    static String digest(List<Signal> shown, int all, boolean waited, boolean ru) {
        List<Signal> signals = shown;
        StringBuilder text = new StringBuilder("<b>").append(ru ? "Сигналов: " + all : all + " signals")
                .append(all > shown.size() ? ru ? ", последние " + shown.size() : ", the latest " + shown.size() : "").append("</b>\n");
        for (Signal s : signals) {
            text.append('\n').append(CLOCK.format(Instant.ofEpochMilli(s.time()))).append("  ").append(escape(ru ? SignalTextRu.title(s) : s.title()));
        }
        if (waited) {
            text.append("\n\n<i>").append(ru ? "Рынок бурный, поэтому собираю сигналы вместе. Получать меньше: /signals" : "A busy market, so signals come together. To get fewer: /signals").append("</i>");
        }
        return text.toString();
    }

    /**
     * A channel post: signals the bot sent a few minutes ago and how the price went since.
     *
     * @param prices current price by symbol; a symbol without one shows no follow-up
     * @param bot    the bot's username, without "@"; empty when unknown
     */
    static String channel(List<Signal> signals, Map<String, Double> prices, long delayMinutes, String bot, String siteUrl) {
        StringBuilder text = new StringBuilder();
        if (signals.size() == 1) {
            Signal s = signals.getFirst();
            text.append("<b>").append(escape(s.title())).append("</b>\n")
                    .append(escape(s.detail())).append('\n');
            since(s, prices.get(s.symbol())).ifPresent(line -> text.append("Since then: ").append(line).append(".\n"));
            text.append("<i>").append(s.type().label()).append(", ").append(CLOCK.format(Instant.ofEpochMilli(s.time()))).append(" UTC</i>");
        } else {
            text.append("<b>").append(signals.size()).append(" signals</b>\n");
            for (Signal s : signals) {
                text.append('\n').append(CLOCK.format(Instant.ofEpochMilli(s.time()))).append("  ").append(escape(s.title()));
                since(s, prices.get(s.symbol())).ifPresent(line -> text.append(", since then ").append(line));
            }
        }
        text.append("\n\n");
        if (!bot.isEmpty()) {
            text.append("The bot had this ").append(delayMinutes).append(" min earlier, as it happened: @").append(bot).append('\n');
        }
        String site = siteLine(siteUrl, false);
        if (!site.isEmpty()) {
            text.append(site).append('\n');
        }
        return text.append("<i>What the market did, not a forecast. Not financial advice.</i>").toString();
    }

    /**
     * A link to the site, tagged so its visit counter files the visitor under Telegram (the
     * permanent link carries the tag on to wherever the site runs). Empty without a site.
     */
    static String siteLine(String siteUrl, boolean ru) {
        if (siteUrl == null || siteUrl.isBlank()) {
            return "";
        }
        String url = siteUrl.strip() + (siteUrl.contains("?") ? "&" : "?") + "utm_source=telegram";
        return (ru ? "График и весь рынок: " : "Chart and the whole market: ") + "<a href=\"" + escape(url) + "\">Pulse</a>";
    }

    private static Optional<String> since(Signal s, Double now) {
        if (now == null || s.price() <= 0) {
            return Optional.empty();
        }
        return Optional.of(Text.pct((now / s.price() - 1) * 100, 2));
    }

    static String alert(AlertFired fired, boolean ru) {
        PriceAlert a = fired.alert();
        if (ru) {
            return "<b>" + Text.base(a.symbol()) + (a.above() ? ": цена поднялась до " : ": цена опустилась до ") + Text.price(a.level()) + "</b>\n"
                    + "Сейчас " + Text.price(fired.price()) + ".\n"
                    + "<i>Ценовой алерт, " + CLOCK.format(Instant.now()) + " UTC</i>";
        }
        return "<b>" + Text.base(a.symbol()) + (a.above() ? " rose to " : " fell to ") + Text.price(a.level()) + "</b>\n"
                + "Now " + Text.price(fired.price()) + ".\n"
                + "<i>Price alert, " + CLOCK.format(Instant.now()) + " UTC</i>";
    }

    static String setupOpened(SetupTrade t) {
        return "<b>" + Text.base(t.symbol()) + " " + t.timeframe() + ": " + (t.direction() == 1 ? "long" : "short") + " setup</b>\n"
                + "Entry " + Text.price(t.entry()) + ", stop " + Text.price(t.stop()) + ", target " + Text.price(t.target()) + " (3R).\n"
                + "<i>Pulse Setups, " + CLOCK.format(t.openedAt()) + " UTC. Not advice.</i>";
    }

    static String setupClosed(SetupTrade t) {
        String how = switch (t.status()) {
            case WON -> "reached its target";
            case LOST -> "was stopped out";
            default -> "ran out of time";
        };
        return "<b>" + Text.base(t.symbol()) + " " + t.timeframe() + " " + (t.direction() == 1 ? "long" : "short") + " " + how + "</b>\n"
                + String.format(java.util.Locale.ROOT, "%+.2fR after fees.", t.resultR()) + "\n"
                + "<i>Pulse Setups, " + CLOCK.format(t.closedAt()) + " UTC</i>";
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
