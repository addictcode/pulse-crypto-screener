package dev.pulse.telegram;

import static dev.pulse.telegram.BotTexts.w;
import static dev.pulse.telegram.TelegramFormat.CLOCK;
import static dev.pulse.telegram.TelegramFormat.escape;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import dev.pulse.account.AccountService;
import dev.pulse.account.DeliverySettings;
import dev.pulse.alert.AlertRejected;
import dev.pulse.alert.AlertService;
import dev.pulse.alert.PriceAlert;
import dev.pulse.ask.Answer;
import dev.pulse.ask.AskService;
import dev.pulse.depth.DensityScanner;
import dev.pulse.depth.OrderBookStore;
import dev.pulse.explain.ExplainService;
import dev.pulse.explain.Explanation;
import dev.pulse.market.MarketStore;
import dev.pulse.premium.PlanLimits;
import dev.pulse.premium.PremiumService;
import dev.pulse.signal.OutcomeStats;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.SignalTextRu;
import dev.pulse.signal.Text;

/**
 * Text commands of the bot. Takes a user id and the raw message, returns the reply as Telegram
 * HTML; it never talks to Telegram itself, which keeps it easy to test.
 */
final class BotCommands {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final int LAST_DEFAULT = 5;
    private static final int LAST_MAX = 15;
    private static final int STATS_DEFAULT_DAYS = 7;
    private static final int STATS_MAX_DAYS = 90;

    private final AccountService accounts;
    private final SignalHistory history;
    private final MarketStore market;
    private final OrderBookStore books;
    private final DensityScanner density;
    private final PremiumService premium;
    private final ExplainService explain;
    private final AskService ask;
    private final BotSymbols symbols;
    private final SettingsCommands settings;
    private final AlertCommands alerts;
    /** What each person last asked about, so "why?" needs no ticker; only the latest few thousand. */
    private final Map<Long, String> about = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
            return size() > 5_000;
        }
    });

    BotCommands(AccountService accounts, SignalHistory history, MarketStore market, OrderBookStore books, DensityScanner density,
                AlertService alerts, PremiumService premium, ExplainService explain, AskService ask) {
        this.ask = ask;
        this.premium = premium;
        this.symbols = new BotSymbols(market);
        this.settings = new SettingsCommands(accounts, premium, symbols);
        this.alerts = new AlertCommands(alerts, market, symbols);
        this.explain = explain;
        this.accounts = accounts;
        this.history = history;
        this.market = market;
        this.books = books;
        this.density = density;
    }

    String handle(long userId, String text) {
        return handle(userId, text, false);
    }

    /** @param ru the sender's Telegram is in Russian: /help answers in Russian */
    String handle(long userId, String text, boolean ru) {
        String[] parts = text.trim().split("\\s+");
        // "/mute@PulseBot 1h" in group chats carries the bot name
        String command = parts[0].toLowerCase(Locale.ROOT).replaceFirst("@.*$", "");
        String arg1 = parts.length > 1 ? parts[1] : null;
        String arg2 = parts.length > 2 ? parts[2] : null;
        try {
            if (!command.startsWith("/")) {
                return ask(userId, text.trim(), ru);
            }
            return switch (command) {
                case "/help" -> "all".equalsIgnoreCase(arg1) ? BotTexts.helpAll(ru) : BotTexts.help(ru);
                case "/status" -> status(userId, ru);
                case "/signals" -> settings.signals(userId, ru);
                case "/on" -> settings.toggle(userId, arg1, true, ru);
                case "/off" -> settings.toggle(userId, arg1, false, ru);
                case "/threshold" -> settings.threshold(userId, arg1, arg2, ru);
                case "/mute" -> settings.mute(userId, arg1, ru);
                case "/watch" -> settings.watch(userId, arg1, limits(userId).watchlist(), ru);
                case "/unwatch" -> settings.unwatch(userId, arg1, ru);
                case "/watchlist" -> settings.watchlist(userId, ru);
                case "/scope" -> settings.scope(userId, arg1, ru);
                case "/why" -> why(userId, arg1, ru);
                case "/ask" -> ask(userId, text.trim().substring(parts[0].length()).trim(), ru);
                case "/last" -> last(arg1, ru);
                case "/stats" -> stats(arg1, ru);
                case "/alert" -> alerts.set(userId, arg1, arg2, limits(userId).alerts(), ru);
                case "/alerts" -> alerts.list(userId, ru);
                case "/unalert" -> alerts.remove(userId, arg1, ru);
                default -> BotTexts.unknown(command, ru);
            };
        } catch (AlertRejected e) {
            return escape(ru ? AlertCommands.rejectedRu(e) : e.getMessage());
        } catch (IllegalArgumentException e) {
            return escape(e.getMessage());
        }
    }

    /** The latest signals for the first message, empty when there are none yet. */
    String latest(boolean ru) {
        List<Signal> signals = history.recent(3);
        return signals.isEmpty() ? "" : lines(signals, ru);
    }

    /** What is held in memory about a person who asked to be forgotten. */
    void forget(long userId) {
        about.remove(userId);
    }

    /** /mute, also from the buttons under a message. */
    String mute(long userId, String arg, boolean ru) {
        return settings.mute(userId, arg, ru);
    }

    private String status(long userId, boolean ru) {
        DeliverySettings settings = accounts.settings(userId);
        long lastHour = history.countSince(Instant.now().minus(Duration.ofHours(1)));
        String delivery;
        if (!accounts.subscribed(userId)) {
            delivery = w(ru, "off, /start turns it on", "выключена, /start включит");
        } else if (settings.mutedUntil() != null && Instant.now().isBefore(settings.mutedUntil())) {
            delivery = w(ru, "muted until ", "пауза до ") + CLOCK.format(settings.mutedUntil()) + " UTC";
        } else {
            delivery = settings.watchlistOnly()
                    ? w(ru, "on, watchlist only (" + settings.watchlist().size() + " symbols)", "включены, только избранное (пар: " + settings.watchlist().size() + ")")
                    : w(ru, "on, all symbols", "включены, все пары");
        }
        return w(ru, "<b>Status</b>\n", "<b>Состояние</b>\n")
                + w(ru, "Market: " + market.symbols().size() + " pairs live\n", "Рынок: пар в работе " + market.symbols().size() + "\n")
                + w(ru, "Order books: " + books.syncedCount() + " of " + books.tracked().size() + " in sync, ",
                        "Стаканы: синхронизировано " + books.syncedCount() + " из " + books.tracked().size() + ", ")
                + density.latest().walls().size() + w(ru, " walls\n", " стен\n")
                + w(ru, "Signals in the last hour: ", "Сигналов за час: ") + lastHour + "\n"
                + w(ru, "Delivery: ", "Доставка: ") + delivery
                + (settings.quiet() == null ? "" : w(ru, "\nQuiet hours: ", "\nТихие часы: ") + QuietCommands.span(settings.quiet()));
    }

    /** The coin's latest event in plain words; the model's words are part of premium while it is on sale. */
    private String why(long userId, String arg, boolean ru) {
        String symbol = symbols.find(arg, ru);
        List<Signal> last = history.recentFor(symbol, 1);
        if (last.isEmpty()) {
            return w(ru, "Nothing sharp has happened to " + Text.base(symbol) + " yet.", "С " + Text.base(symbol) + " пока ничего резкого не происходило.");
        }
        boolean ai = !premium.enabled() || premium.active(accounts.settings(userId).telegramChatId(), Instant.now());
        Signal event = last.getFirst();
        Explanation text = explain.explain(event, ai);
        return "<b>" + escape(Text.base(symbol)) + ", " + WHEN.format(Instant.ofEpochMilli(event.time())) + " UTC</b>\n"
                + escape(text.in(ru)) + "\n<i>" + (text.ai() ? w(ru, "Written by AI from the event's numbers. ", "Написал ИИ по числам события. ") : "")
                + w(ru, "Not financial advice.", "Не финансовый совет.") + "</i>";
    }

    /** Whether a message may wait for the model, so the bot must not hold everybody else's messages meanwhile. */
    static boolean slow(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT);
        return !t.startsWith("/") || t.startsWith("/ask") || t.startsWith("/why");
    }

    /** A question in plain words. "Tell me when BTC falls 5%" sets the alert right away. */
    private String ask(long userId, String question, boolean ru) {
        if (question.isBlank()) {
            return w(ru, "Just write your question, for example: what's up with SOL?", "Просто напиши вопрос, например: что с SOL?");
        }
        Answer answer = ask.ask(question, about.get(userId), ru, new AskService.Asker("chat " + userId, limits(userId).questions()), true);
        if (answer.symbol() != null) {
            about.put(userId, answer.symbol());
        }
        if (answer.alert() != null) {
            PriceAlert created = alerts.set(userId, answer.symbol(), answer.alert().level(), limits(userId).alerts());
            return w(ru, "Alert set: " + AlertCommands.describe(created) + ".\n", "Алерт поставлен: " + AlertCommands.describe(created, true) + ".\n")
                    + escape(String.join("\n", answer.text())) + "\n" + w(ru, "All of them: /alerts", "Все алерты: /alerts");
        }
        return TelegramFormat.answer(answer, ru);
    }

    private PlanLimits limits(long userId) {
        return premium.limits(accounts.settings(userId).telegramChatId(), Instant.now());
    }

    private String last(String arg, boolean ru) {
        int count = LAST_DEFAULT;
        if (arg != null) {
            try {
                count = Math.max(1, Math.min(LAST_MAX, Integer.parseInt(arg)));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(w(ru, "Use a number, e.g. /last 10.", "Нужно число, например /last 10."));
            }
        }
        List<Signal> signals = history.recent(count);
        if (signals.isEmpty()) {
            return w(ru, "No signals yet.", "Сигналов пока нет.");
        }
        return w(ru, "<b>Latest signals</b>, UTC\n", "<b>Последние сигналы</b>, UTC\n") + lines(signals, ru);
    }

    private static String lines(List<Signal> signals, boolean ru) {
        StringBuilder text = new StringBuilder();
        for (Signal s : signals) {
            text.append('\n').append(CLOCK.format(Instant.ofEpochMilli(s.time()))).append("  ").append(escape(ru ? SignalTextRu.title(s) : s.title()));
        }
        return text.toString();
    }

    private String stats(String arg, boolean ru) {
        int days = STATS_DEFAULT_DAYS;
        if (arg != null) {
            try {
                days = Math.max(1, Math.min(STATS_MAX_DAYS, Integer.parseInt(arg.toLowerCase(Locale.ROOT).replace("d", ""))));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(w(ru, "Use a number of days, e.g. /stats 30.", "Нужно число дней, например /stats 30."));
            }
        }
        List<OutcomeStats> stats = history.outcomes(Instant.now().minus(Duration.ofDays(days))).stream()
                .filter(s -> s.measured() > 0)
                .toList();
        if (stats.isEmpty()) {
            return w(ru, "No measured signals in the last " + days + " d yet. Outcomes are taken 5 minutes, 15 minutes and an hour after each signal.",
                    "За последние дни (" + days + ") измеренных сигналов пока нет. Исход берётся через 5 минут, 15 минут и час после сигнала.");
        }
        StringBuilder text = new StringBuilder(w(ru, "<b>After the signal</b>, last " + days + " d\n<pre>", "<b>После сигнала</b>, дней: " + days + "\n<pre>"));
        text.append(String.format(Locale.US, "%-19s %4s %7s %7s %7s%n", "", "n", "5m", "15m", "1h"));
        for (OutcomeStats s : stats) {
            text.append(String.format(Locale.US, "%-19s %4d", s.label(), s.measured()));
            for (OutcomeStats.Cell cell : s.horizons()) {
                text.append(String.format(Locale.US, " %7s", cell.avg() == null ? "–" : Text.pct(cell.avg(), 2, ru)));
            }
            text.append('\n');
        }
        return text.append(w(ru, "</pre>Average price change after the signal fired.", "</pre>Среднее изменение цены после сигнала.")).toString();
    }

    /** Commas in groups of three are thousands (85,000); any other comma is a decimal one: 0,45 is 0.45. */
    private static final Pattern THOUSANDS = Pattern.compile("[1-9]\\d{0,2}(,\\d{3})+(\\.\\d+)?");

    static double number(String arg, boolean ru) {
        String plain = arg.replace("$", "").replace("_", "");
        try {
            return Double.parseDouble(THOUSANDS.matcher(plain).matches() ? plain.replace(",", "") : plain.replace(',', '.'));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(w(ru, "\"" + arg + "\" is not a price.", "«" + arg + "» не похоже на цену. Пример: 85000 или 0,45."));
        }
    }
}
