package dev.pulse.page;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import dev.pulse.market.Liquidation;
import dev.pulse.market.LiquidationTally;
import dev.pulse.market.Liveness;
import dev.pulse.market.MarketStore;
import dev.pulse.market.PositionSide;
import dev.pulse.market.SymbolMetrics;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.SignalTextRu;
import dev.pulse.signal.Text;

/**
 * The words of the pages people find through a search: a coin and the live lists. The page itself
 * is a file of the web server, which asks for these parts while serving it, so a search engine
 * reads the numbers without running a script. Only pairs that exist are built, and each at most
 * once per {@link #TTL_MS}, so neither a crawler nor a made-up address costs anything.
 */
@Service
public class PageService {

    static final long TTL_MS = 10_000;
    /** Coins that go to the sitemap and may be indexed; a page about a pair nobody trades helps nobody. */
    static final int INDEXED = 100;
    static final int ROWS = 30;
    static final int EVENTS = 10;
    /** As for signals: below this a pump is one order. */
    static final double MIN_VOLUME = 5_000_000;
    private static final int RELATED = 8;
    private static final int LIQUIDATIONS_SEEN = 100;
    private static final long DAY_MS = 24 * 3_600_000L;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** @param hero the name and the price, above the live part of the page; empty for a list */
    public record Page(String head, String hero, String body) {
    }

    private record Cached(long at, Page page) {
    }

    private final MarketStore market;
    private final SignalHistory history;
    private final LongSupplier clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public PageService(MarketStore market, SignalHistory history) {
        this(market, history, System::currentTimeMillis);
    }

    PageService(MarketStore market, SignalHistory history, LongSupplier clock) {
        this.market = market;
        this.history = history;
        this.clock = clock;
    }

    /** The pair a page address names: "btc" and "BTC" are BTCUSDT. Empty when it is not listed. */
    public Optional<String> symbol(String base) {
        String symbol = base.toUpperCase(Locale.ROOT) + "USDT";
        return market.isListed(symbol) ? Optional.of(symbol) : Optional.empty();
    }

    public Optional<Page> coin(String base, boolean ru) {
        return symbol(base).flatMap(symbol -> market.metrics(symbol, clock.getAsLong())
                .map(m -> cached("coin/" + symbol + ru, () -> build(m, ru))));
    }

    public Optional<Page> top(String key, boolean ru) {
        return TopList.fromKey(key).map(list -> cached("top/" + key + ru, () -> build(list, ru)));
    }

    /** The coins worth a search engine's visit, most traded first. */
    public List<String> indexed() {
        return market.topByVolume(INDEXED).stream().map(Text::base).toList();
    }

    private Page cached(String key, Supplier<Page> build) {
        long now = clock.getAsLong();
        Cached known = cache.get(key);
        if (known != null && now - known.at() < TTL_MS) {
            return known.page();
        }
        Page page = build.get();
        cache.put(key, new Cached(now, page));
        return page;
    }

    private Page build(SymbolMetrics m, boolean ru) {
        String base = Text.base(m.symbol());
        String title = ru ? base + " сейчас: цена, резкие движения и ликвидации | Pulse" : base + " now: price, sharp moves and liquidations | Pulse";
        String description = ru
                ? "Что происходит с " + base + " на фьючерсах Binance: цена, последние резкие события, фандинг и открытый интерес. Без прогнозов."
                : "What is happening to " + base + " on Binance futures: the price, the latest sharp events, funding and open interest. No forecasts.";
        String hero = "<h1>" + Html.esc(base) + "</h1>\n<p class=\"co-price\"><b id=\"co-price\">" + Text.price(m.price()) + "</b> <span id=\"co-day\">"
                + Html.change(m.ch24h(), 2, ru) + "</span> <small>" + (ru ? "за сутки" : "in 24 hours") + "</small></p>\n";
        return new Page(Html.head(title, description, "/coin/" + Html.path(base) + "/", ru, market.topByVolume(INDEXED).contains(m.symbol())),
                hero, facts(m, ru) + events(m.symbol(), base, ru) + related(m.symbol(), ru));
    }

    private static String facts(SymbolMetrics m, boolean ru) {
        StringBuilder text = new StringBuilder("<section class=\"co-facts\"><h2>").append(ru ? "Цифры за сутки" : "The day in numbers").append("</h2>\n<dl>\n");
        if (m.high24h() != null && m.low24h() != null) {
            fact(text, ru ? "Самая высокая цена" : "Highest price", Text.price(m.high24h()), "");
            fact(text, ru ? "Самая низкая цена" : "Lowest price", Text.price(m.low24h()), "");
        }
        fact(text, ru ? "Оборот" : "Volume", Text.usd(m.vol24h(), ru), ru ? "сколько денег прошло через торги" : "how much money changed hands");
        if (m.live() != null) {
            fact(text, ru ? "Последний час к обычному" : "Last hour to usual", "×" + Text.num(m.live(), 1, ru), ru ? "×1 это обычный час монеты, ×2 вдвое размашистее" : "×1 is a usual hour of the coin, ×2 is twice as wide");
        }
        if (m.oi() != null) {
            fact(text, ru ? "Открытый интерес" : "Open interest", Text.usd(m.oi(), ru), ru ? "сумма всех открытых позиций" : "the sum of all open positions");
        }
        if (m.funding() != null) {
            String who = m.funding() > 0 ? ru ? "платят те, кто ставит на рост" : "paid by those betting on a rise"
                    : m.funding() < 0 ? ru ? "платят те, кто ставит на падение" : "paid by those betting on a fall" : "";
            fact(text, ru ? "Фандинг" : "Funding", Text.pct(m.funding(), 4, ru), who);
        }
        return text.append("</dl></section>\n").toString();
    }

    private static void fact(StringBuilder text, String name, String value, String note) {
        text.append("<div><dt>").append(name).append("</dt><dd>").append(value);
        if (!note.isEmpty()) {
            text.append(" <small>").append(note).append("</small>");
        }
        text.append("</dd></div>\n");
    }

    private String events(String symbol, String base, boolean ru) {
        List<Signal> events = history.recentFor(symbol, EVENTS);
        StringBuilder text = new StringBuilder("<section class=\"co-events\"><h2>").append(ru ? "Последние события" : "Latest events").append("</h2>\n");
        if (events.isEmpty()) {
            return text.append("<p>").append(ru ? "С " + Html.esc(base) + " пока ничего резкого не происходило."
                    : "Nothing sharp has happened to " + Html.esc(base) + " yet.").append("</p></section>\n").toString();
        }
        text.append("<ol>\n");
        for (Signal s : events) {
            text.append("<li><time datetime=\"").append(Instant.ofEpochMilli(s.time())).append("\">").append(WHEN.format(Instant.ofEpochMilli(s.time())))
                    .append("</time> <span>").append(Html.esc(ru ? SignalTextRu.title(s) : s.title())).append("</span>");
            if (s.ret1h() != null) {
                text.append(" <small>").append(ru ? "через час " : "an hour later ").append(Html.change(s.ret1h(), 2, ru)).append("</small>");
            }
            text.append("</li>\n");
        }
        return text.append("</ol>\n<p class=\"si-note\">").append(ru ? "Время UTC. «Через час» это как изменилась цена после события, а не обещание, что так будет снова."
                : "Times are UTC. “An hour later” is how the price changed after the event, not a promise that it will again.").append("</p></section>\n").toString();
    }

    private String related(String symbol, boolean ru) {
        StringBuilder text = new StringBuilder("<nav class=\"si-more\"><h2>").append(ru ? "Другие монеты" : "Other coins").append("</h2>\n<p>");
        market.topByVolume(RELATED + 1).stream().filter(s -> !s.equals(symbol)).limit(RELATED).forEach(s -> text.append(Html.coin(s, ru)).append('\n'));
        return text.append("</p>\n").append(lists(null, ru)).append("</nav>\n").toString();
    }

    private static String lists(TopList current, boolean ru) {
        StringBuilder text = new StringBuilder("<p class=\"si-lists\">");
        for (TopList list : TopList.values()) {
            text.append("<a href=\"").append(Html.prefix(ru)).append("/top/").append(list.key).append("/\"")
                    .append(list == current ? " aria-current=\"page\"" : "").append('>').append(list.name(ru)).append("</a>\n");
        }
        return text.append("</p>\n").toString();
    }

    private Page build(TopList list, boolean ru) {
        long now = clock.getAsLong();
        StringBuilder body = new StringBuilder("<h1>").append(list.title(ru)).append("</h1>\n<p class=\"si-lede\">").append(list.description(ru)).append("</p>\n")
                .append(lists(list, ru));
        if (list == TopList.LIQUIDATIONS) {
            liquidations(body, now, ru);
        } else {
            metrics(body, list, now, ru);
        }
        body.append("<p class=\"si-note\">").append(list.note(ru)).append("</p>\n");
        return new Page(Html.head(list.title(ru) + " | Pulse", list.description(ru) + (ru ? " Без прогнозов." : " No forecasts."),
                "/top/" + list.key + "/", ru, true), "", body.toString());
    }

    private void metrics(StringBuilder body, TopList list, long now, boolean ru) {
        Comparator<SymbolMetrics> order = switch (list) {
            case GAINERS -> Comparator.comparingDouble(m -> -m.ch24h());
            case LOSERS -> Comparator.comparingDouble(SymbolMetrics::ch24h);
            case WAKING -> Comparator.comparingDouble(m -> -m.live());
            case FUNDING -> Comparator.comparingDouble(m -> -Math.abs(m.funding()));
            default -> Comparator.comparingDouble(m -> -m.vol24h());
        };
        List<SymbolMetrics> rows = market.snapshot(now).stream()
                .filter(m -> m.vol24h() >= MIN_VOLUME && m.ch24h() != null)
                .filter(m -> list != TopList.FUNDING || m.funding() != null)
                .filter(m -> list != TopList.WAKING || Liveness.waking(m))
                .filter(m -> list != TopList.GAINERS || m.ch24h() > 0)
                .filter(m -> list != TopList.LOSERS || m.ch24h() < 0)
                .sorted(order).limit(ROWS).toList();
        boolean funding = list == TopList.FUNDING;
        boolean waking = list == TopList.WAKING;
        body.append("<table class=\"si-table\"><thead><tr><th>").append(ru ? "Монета" : "Coin").append("</th><th>").append(ru ? "Цена" : "Price")
                .append("</th><th>").append(funding ? ru ? "Фандинг" : "Funding" : waking ? ru ? "За час" : "1 hour" : ru ? "За сутки" : "24 hours").append("</th><th>")
                .append(waking ? ru ? "К обычному" : "To usual" : ru ? "Оборот" : "Volume").append("</th></tr></thead><tbody>\n");
        for (SymbolMetrics m : rows) {
            body.append("<tr><td>").append(Html.coin(m.symbol(), ru)).append("</td><td>").append(Text.price(m.price())).append("</td><td>")
                    .append(funding ? Html.change(m.funding(), 4, ru) : Html.change(waking ? m.ch1h() : m.ch24h(), 2, ru)).append("</td><td>")
                    .append(waking ? "×" + Text.num(m.live(), 1, ru) : Text.usd(m.vol24h(), ru)).append("</td></tr>\n");
        }
        body.append("</tbody></table>\n");
        if (rows.isEmpty()) {
            boolean quiet = waking && market.liveness().isPresent();
            body.append("<p>").append(quiet ? ru ? "Сейчас таких монет нет: ни у одной час не размашистее обычного вдвое." : "There are none right now: no coin has an hour twice as wide as usual."
                    : ru ? "Данные собираются, загляни через минуту." : "The data is still coming in, look again in a minute.").append("</p>\n");
        }
    }

    private void liquidations(StringBuilder body, long now, boolean ru) {
        LiquidationTally.Totals day = market.liquidatedSince(now - DAY_MS);
        long hours = Math.max(1, Math.round((now - Math.max(day.since(), now - DAY_MS)) / 3_600_000.0));
        body.append("<dl class=\"si-totals\"><div><dt>").append(ru ? "Ставили на рост" : "Bet on a rise").append("</dt><dd class=\"down\">").append(Text.usd(day.longs(), ru))
                .append("</dd></div><div><dt>").append(ru ? "Ставили на падение" : "Bet on a fall").append("</dt><dd class=\"up\">").append(Text.usd(day.shorts(), ru))
                .append("</dd></div><div><dt>").append(ru ? "За сколько часов" : "Hours counted").append("</dt><dd>").append(hours).append("</dd></div></dl>\n");
        List<Liquidation> largest = market.recentLiquidations(LIQUIDATIONS_SEEN).stream()
                .sorted(Comparator.comparingDouble((Liquidation l) -> -l.price() * l.quantity())).limit(ROWS).toList();
        body.append("<table class=\"si-table\"><thead><tr><th>").append(ru ? "Монета" : "Coin").append("</th><th>").append(ru ? "Сумма" : "Size")
                .append("</th><th>").append(ru ? "Ставка" : "Bet").append("</th><th>").append(ru ? "Время, UTC" : "Time, UTC").append("</th></tr></thead><tbody>\n");
        for (Liquidation l : largest) {
            boolean lng = l.side() == PositionSide.LONG;
            body.append("<tr><td>").append(Html.coin(l.symbol(), ru)).append("</td><td>").append(Text.usd(l.price() * l.quantity(), ru)).append("</td><td class=\"")
                    .append(lng ? "down" : "up").append("\">").append(lng ? ru ? "на рост" : "rise" : ru ? "на падение" : "fall").append("</td><td>")
                    .append(Instant.ofEpochMilli(l.time()).toString(), 11, 16).append("</td></tr>\n");
        }
        body.append("</tbody></table>\n");
    }
}
