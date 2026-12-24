package dev.pulse.telegram;

import static dev.pulse.telegram.BotTexts.w;

import java.util.List;
import java.util.Locale;

import dev.pulse.alert.AlertRejected;
import dev.pulse.alert.AlertService;
import dev.pulse.alert.PriceAlert;
import dev.pulse.market.MarketStore;
import dev.pulse.signal.Text;
import lombok.RequiredArgsConstructor;

/** /alert, /alerts and /unalert. */
@RequiredArgsConstructor
final class AlertCommands {

    private final AlertService alerts;
    private final MarketStore market;
    private final BotSymbols symbols;

    String set(long userId, String symbolArg, String levelArg, int max, boolean ru) {
        if (symbolArg == null || levelArg == null) {
            throw new IllegalArgumentException(w(ru, "Usage: /alert BTC 85000.", "Так: /alert BTC 85000."));
        }
        String symbol = symbols.find(symbolArg, ru);
        Double price = market.price(symbol);
        if (price == null) {
            throw new IllegalArgumentException(w(ru, "No live price for " + Text.base(symbol) + " yet, try again in a moment.",
                    "Живой цены " + Text.base(symbol) + " пока нет, попробуй через минуту."));
        }
        PriceAlert created = alerts.create(userId, symbol, BotCommands.number(levelArg, ru), price, max);
        double away = (created.level() / price - 1) * 100;
        return w(ru, "Alert set: " + describe(created) + ".\nNow " + Text.price(price) + ", " + Text.pct(away, 2) + " away.",
                "Алерт поставлен: " + describe(created, true) + ".\nСейчас " + Text.price(price) + ", до уровня " + Text.pct(away, 2, true) + ".");
    }

    /** Sets an alert asked for in plain words; the price may not be known yet. */
    PriceAlert set(long userId, String symbol, double level, int max) {
        Double price = market.price(symbol);
        return alerts.create(userId, symbol, level, price == null ? 0 : price, max);
    }

    String list(long userId, boolean ru) {
        List<PriceAlert> waiting = alerts.waitingFor(userId);
        if (waiting.isEmpty()) {
            return w(ru, "No price alerts. /alert BTC 85000 sets one.", "Ценовых алертов нет. /alert BTC 85000 поставит.");
        }
        StringBuilder text = new StringBuilder(w(ru, "<b>Price alerts</b>\n<pre>", "<b>Ценовые алерты</b>\n<pre>"));
        for (PriceAlert a : waiting) {
            Double price = market.price(a.symbol());
            String away = price == null ? "" : Text.pct((a.level() / price - 1) * 100, 2, ru);
            text.append(String.format(Locale.US, "%-4d %-9s %-5s %12s %8s%n",
                    a.id(), Text.base(a.symbol()), a.above() ? w(ru, "above", "выше") : w(ru, "below", "ниже"), Text.price(a.level()), away));
        }
        return text.append(w(ru, "</pre>/unalert <i>number</i> removes one, /unalert <i>symbol</i> all for a pair.",
                "</pre>/unalert <i>номер</i> убирает один, /unalert <i>тикер</i> уберёт все по паре.")).toString();
    }

    String remove(long userId, String arg, boolean ru) {
        if (arg == null) {
            throw new IllegalArgumentException(w(ru, "Which one? /unalert 12 by number, or /unalert BTC for a whole pair. /alerts lists them.",
                    "Какой? /unalert 12 по номеру или /unalert BTC для всей пары. Список: /alerts."));
        }
        if (arg.length() <= 18 && arg.chars().allMatch(Character::isDigit)) {
            return alerts.remove(userId, Long.parseLong(arg))
                    ? w(ru, "Alert " + arg + " removed.", "Алерт " + arg + " убран.")
                    : w(ru, "No alert number " + arg + ". /alerts lists them.", "Алерта с номером " + arg + " нет. Список: /alerts.");
        }
        String symbol = symbols.find(arg, ru);
        int removed = alerts.removeFor(userId, symbol);
        if (removed == 0) {
            return w(ru, "No alerts on " + Text.base(symbol) + ".", "По " + Text.base(symbol) + " алертов нет.");
        }
        return w(ru, removed + (removed == 1 ? " alert" : " alerts") + " on " + Text.base(symbol) + " removed.",
                "Убрано алертов по " + Text.base(symbol) + ": " + removed + ".");
    }

    static String rejectedRu(AlertRejected e) {
        return switch (e.reason()) {
            case NOT_A_PRICE -> "Уровень должен быть ценой больше нуля.";
            case CURRENT_PRICE -> "Это текущая цена.";
            case LIMIT -> "Алертов уже предельное число. Сначала убери один через /unalert.";
            case DUPLICATE -> "Алерт на этой цене уже есть.";
        };
    }

    static String describe(PriceAlert alert) {
        return describe(alert, false);
    }

    static String describe(PriceAlert alert, boolean ru) {
        return Text.base(alert.symbol()) + (alert.above() ? w(ru, " above ", " выше ") : w(ru, " below ", " ниже ")) + Text.price(alert.level());
    }
}
