package dev.pulse.telegram;

import static dev.pulse.telegram.BotTexts.w;
import static dev.pulse.telegram.TelegramFormat.CLOCK;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.pulse.account.AccountService;
import dev.pulse.account.DeliverySettings;
import dev.pulse.premium.PremiumService;
import dev.pulse.signal.SignalType;
import dev.pulse.signal.Text;
import lombok.RequiredArgsConstructor;

/** Which signals a person gets: types and thresholds, the pause, the watchlist and its scope. */
@RequiredArgsConstructor
final class SettingsCommands {

    private static final Pattern DURATION = Pattern.compile("(\\d{1,3})\\s*([mhd])");

    private final AccountService accounts;
    private final PremiumService premium;
    private final BotSymbols symbols;

    String signals(long userId, boolean ru) {
        DeliverySettings settings = accounts.settings(userId);
        StringBuilder text = new StringBuilder(w(ru, "<b>Signals</b>\n<pre>", "<b>Сигналы</b>\n<pre>"));
        for (SignalType type : SignalType.values()) {
            boolean on = !settings.disabled().contains(type);
            double threshold = settings.thresholdFor(type);
            String sign = type.higherIsStronger() ? "≥" : "≤";
            text.append(String.format(Locale.US, "%-4s %-8s %s %s%s%n",
                    on ? w(ru, "on", "вкл") : w(ru, "off", "выкл"), type.key(), sign, formatThreshold(type, threshold, ru),
                    threshold == type.floor() ? "" : w(ru, " (custom)", " (свой)")));
        }
        text.append(w(ru, "</pre>Types: ", "</pre>Типы: "));
        text.append(String.join(", ", Arrays.stream(SignalType.values()).map(t -> t.key() + " = " + (ru ? Presets.descriptionRu(t) : t.description())).toList()));
        return text.append(w(ru, "\n\nA preset sets them all at once:", "\n\nПресет настроит всё разом:")).toString();
    }

    String toggle(long userId, String arg, boolean enabled, boolean ru) {
        if (arg == null) {
            throw new IllegalArgumentException(w(ru, "Which type? e.g. /" + (enabled ? "on" : "off") + " pump, or all.",
                    "Какой тип? Например, /" + (enabled ? "on" : "off") + " pump, или all."));
        }
        if (arg.equalsIgnoreCase("all")) {
            for (SignalType type : SignalType.values()) {
                accounts.setEnabled(userId, type, enabled);
            }
            return w(ru, "All signal types " + (enabled ? "on." : "off."), "Все типы сигналов " + (enabled ? "включены." : "выключены."));
        }
        SignalType type = type(arg, ru);
        accounts.setEnabled(userId, type, enabled);
        return w(ru, type.label() + " signals " + (enabled ? "on." : "off."), Presets.labelRu(type) + ": " + (enabled ? "включены." : "выключены."));
    }

    String threshold(long userId, String typeArg, String valueArg, boolean ru) {
        if (typeArg == null || valueArg == null) {
            throw new IllegalArgumentException(w(ru, "Usage: /threshold pump 3, or /threshold pump default.", "Так: /threshold pump 3 или /threshold pump default."));
        }
        SignalType type = type(typeArg, ru);
        String label = ru ? Presets.labelRu(type) : type.label();
        if (valueArg.equalsIgnoreCase("default")) {
            accounts.setThreshold(userId, type, null);
            return w(ru, label + " back to the default " + formatThreshold(type, type.floor(), ru) + ".",
                    label + ": снова порог по умолчанию, " + formatThreshold(type, type.floor(), ru) + ".");
        }
        double value;
        try {
            value = Double.parseDouble(valueArg.replace(",", ".").replace("%", "").replace("$", "").replace("x", ""));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(w(ru, "\"" + valueArg + "\" is not a number.", "«" + valueArg + "» не число."));
        }
        if (!type.isAllowedThreshold(value)) {
            String limit = type.higherIsStronger() ? w(ru, "lower than", "ниже") : w(ru, "higher than", "выше");
            throw new IllegalArgumentException(w(ru, label + " cannot go " + limit + " " + formatThreshold(type, type.floor(), ru) + ": the detector does not look below that.",
                    label + ": порог не может быть " + limit + " " + formatThreshold(type, type.floor(), ru) + ", детектор ниже не смотрит."));
        }
        accounts.setThreshold(userId, type, value);
        return w(ru, label + " threshold set to " + formatThreshold(type, value, ru) + ".", label + ": порог " + formatThreshold(type, value, ru) + ".");
    }

    String mute(long userId, String arg, boolean ru) {
        if (arg == null) {
            throw new IllegalArgumentException(w(ru, "For how long? e.g. /mute 30m, /mute 2h, /mute off.", "На сколько? Например, /mute 30m, /mute 2h, /mute off."));
        }
        if (arg.equalsIgnoreCase("off")) {
            accounts.mute(userId, null);
            return w(ru, "Unmuted. Signals are back on.", "Пауза снята, сигналы снова идут.");
        }
        Matcher m = DURATION.matcher(arg.toLowerCase(Locale.ROOT));
        if (!m.matches()) {
            throw new IllegalArgumentException(w(ru, "Use minutes, hours or days: 30m, 2h, 1d.", "Минуты, часы или дни: 30m, 2h, 1d."));
        }
        long amount = Long.parseLong(m.group(1));
        Duration duration = switch (m.group(2)) {
            case "m" -> Duration.ofMinutes(amount);
            case "h" -> Duration.ofHours(amount);
            default -> Duration.ofDays(amount);
        };
        Instant until = accounts.mute(userId, duration);
        return w(ru, "Muted until " + CLOCK.format(until) + " UTC. /mute off to resume earlier.",
                "Пауза до " + CLOCK.format(until) + " UTC. /mute off снимет раньше.");
    }

    String watch(long userId, String arg, int max, boolean ru) {
        String symbol = symbols.find(arg, ru);
        return switch (accounts.watch(userId, symbol, max)) {
            case ADDED -> w(ru, Text.base(symbol) + " added to your watchlist.", Text.base(symbol) + " теперь в избранном.");
            case ALREADY -> w(ru, Text.base(symbol) + " is already on your watchlist.", Text.base(symbol) + " уже в избранном.");
            case FULL -> w(ru, "Your watchlist is full: " + max + " pairs. /unwatch removes one.",
                    "Избранное заполнено, пар: " + max + ". /unwatch уберёт лишнюю.") + more(ru);
        };
    }

    /** Where a limit can be raised, said only while there is something to buy. */
    private String more(boolean ru) {
        return premium.enabled() ? w(ru, " /premium raises the limit.", " /premium увеличит предел.") : "";
    }

    String unwatch(long userId, String arg, boolean ru) {
        String symbol = symbols.find(arg, ru);
        return accounts.unwatch(userId, symbol)
                ? w(ru, Text.base(symbol) + " removed from your watchlist.", Text.base(symbol) + " убрана из избранного.")
                : w(ru, Text.base(symbol) + " was not on your watchlist.", Text.base(symbol) + " не было в избранном.");
    }

    String watchlist(long userId, boolean ru) {
        DeliverySettings settings = accounts.settings(userId);
        if (settings.watchlist().isEmpty()) {
            return w(ru, "Your watchlist is empty. /watch WIF adds a pair.", "Избранное пустое. /watch WIF добавит пару.");
        }
        return w(ru, "<b>Watchlist</b>\n", "<b>Избранное</b>\n") + String.join(", ", settings.watchlist().stream().map(Text::base).toList())
                + (settings.watchlistOnly() ? w(ru, "\nYou get signals only for these.", "\nСигналы приходят только по ним.")
                        : w(ru, "\nYou get signals for all pairs; /scope watchlist narrows it.", "\nСигналы приходят по всем парам; /scope watchlist оставит только эти."));
    }

    String scope(long userId, String arg, boolean ru) {
        if ("all".equalsIgnoreCase(arg)) {
            accounts.setWatchlistOnly(userId, false);
            return w(ru, "Signals for all pairs.", "Сигналы по всем парам.");
        }
        if ("watchlist".equalsIgnoreCase(arg)) {
            accounts.setWatchlistOnly(userId, true);
            int n = accounts.settings(userId).watchlist().size();
            return w(ru, "Signals only for your watchlist (" + n + " pairs).", "Сигналы только по избранному (пар: " + n + ").");
        }
        throw new IllegalArgumentException(w(ru, "Use /scope all or /scope watchlist.", "Так: /scope all или /scope watchlist."));
    }

    private SignalType type(String arg, boolean ru) {
        Optional<SignalType> type = SignalType.fromKey(arg);
        String keys = String.join(", ", Arrays.stream(SignalType.values()).map(SignalType::key).toList());
        return type.orElseThrow(() -> new IllegalArgumentException(w(ru, "Unknown type \"" + arg + "\". Types: " + keys + ".",
                "Нет такого типа «" + arg + "». Типы: " + keys + ".")));
    }

    private static String formatThreshold(SignalType type, double value, boolean ru) {
        return switch (type.unit()) {
            case "$" -> Text.usd(value, ru);
            case "×" -> Text.num(value, 1, ru) + "×";
            default -> Text.num(value, value < 1 ? 2 : 1, ru) + "%";
        };
    }
}
