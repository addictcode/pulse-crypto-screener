package dev.pulse.ask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import dev.pulse.ask.Answer.Figure;
import dev.pulse.ask.Answer.Row;
import dev.pulse.depth.BookSide;
import dev.pulse.depth.Wall;
import dev.pulse.market.LiquidationTally;
import dev.pulse.market.Liveness;
import dev.pulse.market.SymbolMetrics;
import dev.pulse.signal.HourAfter;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalType;
import dev.pulse.signal.Text;

/**
 * Answers without a model: always there, instant, and never saying more than the numbers do.
 * One instance a request, in the language of the page.
 */
final class RuleAnswers {

    /** As for signals: below this a move of the price is one order. */
    static final double MIN_VOLUME = 5_000_000;
    private static final int ROWS = 6;

    private final boolean ru;

    RuleAnswers(boolean ru) {
        this.ru = ru;
    }

    // ---------- a coin ----------

    Answer coin(Question q, CoinFacts f) {
        String coin = f.coin();
        Signal event = f.event();
        Answer answer = switch (q.topic()) {
            case WHY -> answer(q, f, headline(f), why(f), overview(f));
            case VOLUME -> answer(q, f, volumeTitle(f), List.of(w("Pace compares the last five minutes with the usual pace of the last hour.",
                    "Темп сравнивает последние пять минут с обычным темпом за час.")), volume(f));
            case OPEN_INTEREST -> answer(q, f, interestTitle(f), List.of(w("Open interest is the sum of all open positions. It grows when new money enters and shrinks when positions are closed. It does not say which side is right.",
                    "Открытый интерес это сумма всех открытых позиций. Он растёт, когда заходят новые деньги, и падает, когда сделки закрывают. Какая сторона права, он не говорит.")), volume(f));
            case FUNDING -> answer(q, f, fundingTitle(f), List.of(w("Funding is a fee between traders, paid every few hours. The side with more money in it usually pays the other.",
                    "Фандинг это плата между трейдерами раз в несколько часов. Обычно платит та сторона, где денег больше.")), funding(f));
            case LIQUIDATIONS -> answer(q, f, liquidationsTitle(f), liquidations(f), liquidationFigures(f));
            case AFTER -> after(q, f, event);
            case FORECAST -> answer(q, f, w("Nobody knows, and Pulse does not guess", "Этого не знает никто, и Pulse не гадает"), forecast(coin), overview(f));
            case LEVELS -> answer(q, f, levelsTitle(f), List.of(w("Pulse draws no support or resistance: such lines are a guess. These are orders really standing in the Binance book. They can be filled or taken away at any moment.",
                    "Линий поддержки и сопротивления Pulse не рисует: это догадка. Здесь заявки, которые правда стоят в стакане Binance. Их могут исполнить или убрать в любой момент.")), levels(f));
            case ALERT -> alert(q, f);
            case WAKING -> answer(q, f, livenessTitle(f), List.of(howLively()), overview(f));
            default -> answer(q, f, headline(f), told(f), overview(f));
        };
        Odds odds = switch (q.topic()) {
            case FORECAST -> Odds.after(event != null && Odds.after(event.type()) != null ? event.type() : SignalType.PUMP);
            case OVERVIEW, WHY -> event == null ? null : Odds.after(event.type());
            default -> answer.odds();
        };
        return new Answer(answer.symbol(), answer.topic(), answer.title(), answer.text(), false, false, null, answer.figures(), event, odds,
                q.topic() == Topic.ALERT ? List.of() : f.measured(), List.of(), answer.alert(), next(q.topic(), coin));
    }

    private Answer answer(Question q, CoinFacts f, String title, List<String> text, List<Figure> figures) {
        return new Answer(f.m().symbol(), q.topic(), title, text, false, false, null, figures, null, null, List.of(), List.of(), null, List.of());
    }

    /** What stands out most, in one line. */
    private String headline(CoinFacts f) {
        SymbolMetrics m = f.m();
        String coin = f.coin();
        if (m.ch1h() == null) {
            // the last hour is still loading after a start, the day comes with the first ticker
            return m.ch24h() == null ? w("Pulse has just started watching " + coin, coin + ": Pulse только начал за ней смотреть")
                    : coin + ": " + signed(m.ch24h(), 1) + w(" in a day", " за сутки");
        }
        if (Math.abs(m.ch1h()) >= 3) {
            return m.ch1h() > 0 ? w(coin + " is up " + abs(m.ch1h(), 1) + " in an hour", coin + " за час вырос на " + abs(m.ch1h(), 1))
                    : w(coin + " is down " + abs(m.ch1h(), 1) + " in an hour", coin + " за час упал на " + abs(m.ch1h(), 1));
        }
        if (m.surge() != null && m.surge() >= 3) {
            return w(coin + " trades " + Text.num(m.surge(), 1) + " times faster than over the last hour", coin + ": торгуют в " + num(m.surge(), 1) + " раза активнее, чем в среднем за час");
        }
        // "calm" is a claim too: with a real move on either window the line says the move itself
        if (Math.abs(m.ch1h()) < 1 && (m.ch24h() == null || Math.abs(m.ch24h()) < 5)) {
            return w(coin + " is calm right now", coin + ": сейчас спокойно");
        }
        String hour = signed(m.ch1h(), 1) + w(" in an hour", " за час");
        return coin + ": " + (m.ch24h() == null ? hour : hour + ", " + signed(m.ch24h(), 1) + w(" in a day", " за сутки"));
    }

    private List<String> told(CoinFacts f) {
        if (f.told() == null) {
            return List.of(w("Pulse has seen no sharp events on it in the last 24 hours.", "За последние сутки резких событий по монете Pulse не видел."));
        }
        return List.of(w("The latest event, " + ago(f.event().time(), f.now()) + ". ", "Последнее событие, " + ago(f.event().time(), f.now()) + ". ") + f.told().in(ru));
    }

    private List<String> why(CoinFacts f) {
        List<String> text = new ArrayList<>(told(f));
        text.add(w("Pulse sees trades, not news, so it does not name a cause. What the trades show is in the numbers.",
                "Pulse видит сделки, а не новости, поэтому причину не называет. Что показывают сделки, видно в цифрах."));
        return text;
    }

    private List<String> forecast(String coin) {
        return List.of(w("We checked " + String.format(Locale.US, "%,d", Odds.ALL) + " sharp events on Binance futures. An hour later the price had gone further the same way in fewer than half of the cases.",
                        "Мы проверили " + String.format(Locale.US, "%,d", Odds.ALL).replace(',', ' ') + " резких событий на фьючерсах Binance. Через час цена ушла дальше в ту же сторону меньше чем в половине случаев."),
                w("What can be known is what is happening to " + coin + " right now.", "Знать можно то, что происходит с " + coin + " прямо сейчас."));
    }

    private Answer after(Question q, CoinFacts f, Signal event) {
        SignalType asked = kindIn(q.text());
        SignalType kind = asked != null ? asked : event != null && Odds.after(event.type()) != null ? event.type() : SignalType.PUMP;
        Answer plain = answer(q, f, oddsTitle(kind), List.of(livelier(kind)), overview(f));
        return new Answer(plain.symbol(), plain.topic(), plain.title(), plain.text(), false, false, null, plain.figures(), null, Odds.after(kind),
                List.of(), List.of(), null, List.of());
    }

    private static SignalType kindIn(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        return s.matches(".*(памп|рост|pump|rise).*") ? SignalType.PUMP
                : s.matches(".*(дамп|паден|dump|fall|drop).*") ? SignalType.DUMP
                : s.matches(".*(объ[её]м|всплеск|volume|burst).*") ? SignalType.VOLUME : null;
    }

    private String oddsTitle(SignalType kind) {
        return switch (kind) {
            case DUMP -> w("After a sharp fall it is close to a coin flip", "После резкого падения почти как монетка");
            case VOLUME -> w("After a burst of trading it is close to a coin flip", "После всплеска торгов почти как монетка");
            default -> w("After a sharp rise it is close to a coin flip", "После резкого роста почти как монетка");
        };
    }

    /** How much wider the next hour is on average, see {@link HourAfter}. */
    private String livelier(SignalType kind) {
        String times = Text.num(HourAfter.times(kind), 1);
        return w("The direction is not known, but the hour after such an event is livelier: on average the price travels " + times + " times further than in an ordinary hour of the same coin.",
                "Направление неизвестно, но час после такого события живее: в среднем цена проходит в " + times.replace('.', ',') + " раза больше, чем за обычный час той же монеты.");
    }

    // ---------- the numbers ----------

    private List<Figure> overview(CoinFacts f) {
        SymbolMetrics m = f.m();
        List<Figure> out = new ArrayList<>();
        change(out, w("In an hour", "За час"), m.ch1h());
        change(out, w("In 24 hours", "За сутки"), m.ch24h());
        pace(out, m);
        out.add(plain(w("Traded in 24 hours", "Оборот за сутки"), usd(m.vol24h()), ""));
        interest(out, m);
        fundingFigure(out, m);
        return out;
    }

    private List<Figure> volume(CoinFacts f) {
        SymbolMetrics m = f.m();
        List<Figure> out = new ArrayList<>();
        pace(out, m);
        out.add(plain(w("Traded in 24 hours", "Оборот за сутки"), usd(m.vol24h()), ""));
        interest(out, m);
        change(out, w("Price in an hour", "Цена за час"), m.ch1h());
        return out;
    }

    private List<Figure> funding(CoinFacts f) {
        List<Figure> out = new ArrayList<>();
        fundingFigure(out, f.m());
        interest(out, f.m());
        change(out, w("Price in 24 hours", "Цена за сутки"), f.m().ch24h());
        return out;
    }

    private List<Figure> liquidationFigures(CoinFacts f) {
        List<Figure> out = new ArrayList<>();
        out.add(plain(w("Bets on a rise", "Ставки на рост"), usd(f.longs()), w("closed by force in 5 min", "закрыто силой за 5 мин")));
        out.add(plain(w("Bets on a fall", "Ставки на падение"), usd(f.shorts()), w("closed by force in 5 min", "закрыто силой за 5 мин")));
        change(out, w("Price in an hour", "Цена за час"), f.m().ch1h());
        interest(out, f.m());
        return out;
    }

    private List<Figure> levels(CoinFacts f) {
        List<Figure> out = new ArrayList<>();
        wall(out, f.nearest(BookSide.ASK), w("Large sell order", "Крупная продажа"));
        wall(out, f.nearest(BookSide.BID), w("Large buy order", "Крупная покупка"));
        if (f.m().high24h() != null && f.m().low24h() != null) {
            out.add(plain(w("Highest in 24 hours", "Максимум за сутки"), Text.price(f.m().high24h()), ""));
            out.add(plain(w("Lowest in 24 hours", "Минимум за сутки"), Text.price(f.m().low24h()), ""));
        }
        return out;
    }

    private void wall(List<Figure> out, Wall wall, String label) {
        if (wall != null) {
            String away = num(Math.abs(wall.distance()), 2) + "%";
            out.add(plain(label, usd(wall.size()), Text.price(wall.price()) + ", " + (wall.side() == BookSide.BID ? w(away + " below", "на " + away + " ниже") : w(away + " above", "на " + away + " выше"))));
        }
    }

    private void change(List<Figure> out, String label, Double value) {
        if (value != null) {
            out.add(new Figure(label, signed(value, 2), value > 0 ? "up" : value < 0 ? "down" : "", ""));
        }
    }

    private void pace(List<Figure> out, SymbolMetrics m) {
        if (m.surge() != null) {
            out.add(plain(w("Trading pace", "Темп торгов"), "×" + num(m.surge(), 1), w("last 5 min against the hour", "5 минут против часа")));
        }
    }

    private void interest(List<Figure> out, SymbolMetrics m) {
        if (m.oi() != null) {
            out.add(plain(w("Open positions", "Открытые позиции"), usd(m.oi()), m.oiCh15m() == null ? "" : signed(m.oiCh15m(), 1) + w(" in 15 min", " за 15 мин")));
        }
    }

    private void fundingFigure(List<Figure> out, SymbolMetrics m) {
        if (m.funding() != null) {
            out.add(plain(w("Funding", "Фандинг"), signed(m.funding(), 4), m.funding() > 0 ? w("bets on a rise pay", "платят ставки на рост")
                    : m.funding() < 0 ? w("bets on a fall pay", "платят ставки на падение") : ""));
        }
    }

    private static Figure plain(String label, String value, String note) {
        return new Figure(label, value, "", note);
    }

    // ---------- titles ----------

    private String volumeTitle(CoinFacts f) {
        Double surge = f.m().surge();
        if (surge == null) {
            return w("Pulse has no hour of trades to compare with yet", "Часа торгов для сравнения пока нет");
        }
        return surge >= 1.5 ? w(f.coin() + " trades " + Text.num(surge, 1) + " times faster than over the hour", f.coin() + ": темп торгов в " + num(surge, 1) + " раза выше, чем за час")
                : surge <= 0.6 ? w(f.coin() + " trades slower than over the hour", f.coin() + ": торгуют тише, чем в среднем за час")
                : w(f.coin() + " trades at its usual pace", f.coin() + ": торгуют в обычном темпе");
    }

    private String interestTitle(CoinFacts f) {
        Double change = f.m().oiCh15m();
        if (change == null || Math.abs(change) < 1) {
            return w("Positions in " + f.coin() + " are barely changing", f.coin() + ": позиции почти не меняются");
        }
        return change > 0 ? w("Positions in " + f.coin() + " are growing", f.coin() + ": позиции растут")
                : w("Positions in " + f.coin() + " are being closed", f.coin() + ": позиции закрывают");
    }

    private String fundingTitle(CoinFacts f) {
        Double rate = f.m().funding();
        if (rate == null) {
            return w("There is no funding rate yet", "Ставки фандинга пока нет");
        }
        return rate == 0 ? w("Nobody pays right now", "Сейчас не платит никто")
                : rate > 0 ? w("Those who bet on a rise pay", "Платят те, кто ставит на рост") : w("Those who bet on a fall pay", "Платят те, кто ставит на падение");
    }

    private String liquidationsTitle(CoinFacts f) {
        double total = f.longs() + f.shorts();
        if (total <= 0) {
            return w("No liquidations in the last 5 minutes", "За 5 минут ликвидаций не было");
        }
        return f.longs() >= f.shorts() ? w("Mostly bets on a rise were closed", "Закрывали в основном ставки на рост")
                : w("Mostly bets on a fall were closed", "Закрывали в основном ставки на падение");
    }

    private List<String> liquidations(CoinFacts f) {
        List<String> text = new ArrayList<>();
        f.signals().stream().filter(s -> s.type() == SignalType.LIQUIDATIONS && f.now() - s.time() < CoinFacts.DAY_MS).findFirst().ifPresent(s ->
                text.add(w("The latest big one, " + ago(s.time(), f.now()) + ": " + usd(s.value()) + (s.direction() < 0 ? " of bets on a rise in 5 minutes." : " of bets on a fall in 5 minutes."),
                        "Последняя крупная, " + ago(s.time(), f.now()) + ": " + usd(s.value()) + (s.direction() < 0 ? " ставок на рост за 5 минут." : " ставок на падение за 5 минут."))));
        text.add(w("The exchange closes a trade by force when a leveraged bet runs out of money. Binance reports only a part of them, so the real sums are larger.",
                "Биржа закрывает сделку силой, когда у ставки с плечом кончаются деньги. Binance сообщает только часть таких закрытий, настоящие суммы больше."));
        return text;
    }

    private String levelsTitle(CoinFacts f) {
        Wall bid = f.nearest(BookSide.BID);
        Wall ask = f.nearest(BookSide.ASK);
        if (bid == null && ask == null) {
            return w("No large orders near the price right now", "Рядом с ценой крупных заявок сейчас нет");
        }
        Wall wall = bid == null || ask != null && Math.abs(ask.distance()) < Math.abs(bid.distance()) ? ask : bid;
        String away = num(Math.abs(wall.distance()), 2) + "%";
        return wall.side() == BookSide.BID ? w(usd(wall.size()) + " to buy, " + away + " below the price", "Заявка на покупку " + usd(wall.size()) + ", на " + away + " ниже цены")
                : w(usd(wall.size()) + " to sell, " + away + " above the price", "Заявка на продажу " + usd(wall.size()) + ", на " + away + " выше цены");
    }

    // ---------- an alert ----------

    private Answer alert(Question q, CoinFacts f) {
        double price = f.m().price();
        String coin = f.coin();
        if (q.level() == null) {
            return answer(q, f, w("What price should " + coin + " reach?", "При какой цене " + coin + " написать?"),
                    List.of(w("Now it is " + Text.price(price) + ". Say it like this: “tell me when " + coin + " falls 5%” or name a price.",
                            "Сейчас " + Text.price(price) + ". Напиши так: «сообщи, если " + coin + " упадёт на 5%», или назови цену.")), List.of());
        }
        double level = rounded(q.level().from(price));
        double away = (level / price - 1) * 100;
        Answer plain = answer(q, f, level > price ? w("Alert: " + coin + " rises to " + Text.price(level), "Алерт: " + coin + " дорастёт до " + Text.price(level))
                : w("Alert: " + coin + " falls to " + Text.price(level), "Алерт: " + coin + " опустится до " + Text.price(level)),
                List.of(w("Now " + Text.price(price) + ", " + signed(away, 2) + " to go. The bot writes once, when the price gets there.",
                        "Сейчас " + Text.price(price) + ", до цели " + signed(away, 2) + ". Бот напишет один раз, когда цена дойдёт.")), List.of());
        return new Answer(plain.symbol(), plain.topic(), plain.title(), plain.text(), false, false, null, List.of(), null, null, List.of(), List.of(),
                new Answer.Alert(f.m().symbol(), level, start(coin, level)), List.of());
    }

    /** Five digits that matter: "5% below" must not become 80912.34567. */
    static double rounded(double level) {
        return new java.math.BigDecimal(level).round(new java.math.MathContext(6)).doubleValue();
    }

    /** Telegram lets only Latin letters, digits, "_" and "-" into a start link, 64 of them. */
    static String start(String coin, double level) {
        String start = "alert-" + coin + "-" + new java.math.BigDecimal(String.valueOf(level)).stripTrailingZeros().toPlainString().replace('.', '_');
        return start.matches("[A-Za-z0-9_-]{1,64}") ? start : null;
    }

    // ---------- the market ----------

    Answer market(Question q, List<SymbolMetrics> all, LiquidationTally.Totals liquidated, Liveness liveness) {
        List<SymbolMetrics> traded = all.stream().filter(m -> m.vol24h() >= MIN_VOLUME).toList();
        boolean compares = switch (q.topic()) {
            case OVERVIEW, WHY, GAINERS, LOSERS, WAKING, OPEN_INTEREST, VOLUME -> true;
            default -> false;
        };
        // right after a start only some coins have an hour of trades: "the most" among those is not the most
        if (compares && traded.stream().filter(m -> m.ch1h() != null).count() < Math.max(1, traded.size() * 0.8)) {
            return general(q, w("Pulse has just started", "Pulse только что запустился"), List.of(w("It is still loading the last hour of trades to compare the coins. Ask again in a few minutes, or ask about one coin.",
                    "Он ещё загружает последний час торгов, чтобы сравнить монеты. Спроси через пару минут или спроси про одну монету.")), null);
        }
        return switch (q.topic()) {
            case GAINERS -> rows(q, w("What rose most in an hour", "Что сильнее всего выросло за час"), traded, SymbolMetrics::ch1h, true, 2);
            case LOSERS -> rows(q, w("What fell most in an hour", "Что сильнее всего упало за час"), traded, SymbolMetrics::ch1h, false, 2);
            case FUNDING -> rows(q, w("Where funding is furthest from zero", "Где фандинг дальше всего от нуля"), traded.stream()
                    .filter(m -> m.funding() != null).sorted(Comparator.comparingDouble((SymbolMetrics m) -> Math.abs(m.funding())).reversed()).limit(ROWS).toList(), SymbolMetrics::funding, null, 4);
            case OPEN_INTEREST -> rows(q, w("Where positions grow fastest", "Где позиции растут быстрее всего"), traded, SymbolMetrics::oiCh15m, true, 1);
            case VOLUME -> pace(q, traded);
            case WAKING -> waking(q, traded, liveness);
            case LIQUIDATIONS -> marketLiquidations(q, liquidated);
            case FORECAST -> general(q, w("Nobody knows, and Pulse does not guess", "Этого не знает никто, и Pulse не гадает"), forecast(w("a coin", "монетой")), Odds.after(SignalType.PUMP));
            case AFTER -> {
                SignalType kind = kindIn(q.text()) == null ? SignalType.PUMP : kindIn(q.text());
                yield general(q, oddsTitle(kind), List.of(livelier(kind)), Odds.after(kind));
            }
            case ALERT, LEVELS -> general(q, w("Which coin?", "Про какую монету?"), List.of(q.topic() == Topic.ALERT
                    ? w("Name it and the price: “tell me when BTC falls 5%”.", "Назови её и цену: «сообщи, если BTC упадёт на 5%».")
                    : w("Name it: “large orders in ETH”.", "Назови её: «крупные заявки по ETH».")), null);
            case UNKNOWN -> unknown(q);
            default -> overview(q, traded, liquidated, liveness);
        };
    }

    private Answer unknown(Question q) {
        return q.missing() != null
                ? general(q, w("There is no " + q.missing() + " here", "Монеты " + q.missing() + " здесь нет"),
                        List.of(w("Pulse watches coins that have USDT futures on Binance. Check the ticker or ask about another coin.",
                                "Pulse следит за монетами, у которых есть USDT-фьючерс на Binance. Проверь тикер или спроси про другую.")), null)
                : general(q, w("I answer about coins and the market", "Отвечаю про монеты и рынок"),
                        List.of(w("Name a coin by its ticker, such as BTC, or ask what is rising right now.", "Назови монету по тикеру, например BTC, или спроси, что сейчас растёт.")), null);
    }

    private Answer overview(Question q, List<SymbolMetrics> traded, LiquidationTally.Totals liquidated, Liveness liveness) {
        List<SymbolMetrics> known = traded.stream().filter(m -> m.ch1h() != null).toList();
        long up = known.stream().filter(m -> m.ch1h() > 0).count();
        int share = (int) Math.round(up * 100.0 / known.size());
        String title = share >= 65 ? w("Most of the market is rising", "Большая часть рынка растёт")
                : share <= 35 ? w("Most of the market is falling", "Большая часть рынка падает") : w("The market is split", "Рынок разделился");
        List<Figure> figures = new ArrayList<>();
        figures.add(plain(w("Coins up in an hour", "Растут за час"), share + "%", w(up + " of " + known.size(), up + " из " + known.size())));
        if (liveness != null) {
            figures.add(plain(w("Liveliness", "Живость рынка"), "×" + num(liveness.times(), 1), mood(liveness)));
        }
        for (String symbol : List.of("BTCUSDT", "ETHUSDT")) {
            known.stream().filter(m -> m.symbol().equals(symbol)).findFirst().ifPresent(m -> change(figures, Text.base(symbol) + w(" in an hour", " за час"), m.ch1h()));
        }
        if (liquidated.total() > 0) {
            figures.add(plain(w("Liquidated", "Ликвидировано"), usd(liquidated.total()), sinceWords(liquidated)));
        }
        List<SymbolMetrics> movers = known.stream().sorted(Comparator.comparingDouble((SymbolMetrics m) -> Math.abs(m.ch1h())).reversed()).limit(ROWS).toList();
        return new Answer(null, q.topic(), title, List.of(w("The sharpest moves of the last hour are below.", "Ниже самые резкие движения за последний час.")), false, false, null,
                figures, null, null, List.of(), movers.stream().map(m -> row(m, m.ch1h(), 2)).toList(), null, marketNext(q.topic()));
    }

    private String sinceWords(LiquidationTally.Totals t) {
        long hours = Math.max(1, Math.round((System.currentTimeMillis() - t.since()) / 3_600_000.0));
        return w("in " + hours + " h", "за " + hours + " ч");
    }

    private Answer marketLiquidations(Question q, LiquidationTally.Totals t) {
        String title = t.total() <= 0 ? w("Pulse has seen no liquidations yet", "Ликвидаций Pulse пока не видел")
                : t.longs() >= t.shorts() ? w("Mostly bets on a rise were closed", "Закрывали в основном ставки на рост") : w("Mostly bets on a fall were closed", "Закрывали в основном ставки на падение");
        return new Answer(null, q.topic(), title, List.of(w("Binance reports only a part of forced closings, so the real sums are larger.", "Binance сообщает только часть принудительных закрытий, настоящие суммы больше.")),
                false, false, null, List.of(plain(w("Bets on a rise", "Ставки на рост"), usd(t.longs()), sinceWords(t)), plain(w("Bets on a fall", "Ставки на падение"), usd(t.shorts()), sinceWords(t))),
                null, null, List.of(), List.of(), null, marketNext(q.topic()));
    }

    /** @param highest largest first; false: smallest first; null: the list is in order already */
    private Answer rows(Question q, String title, List<SymbolMetrics> coins, Function<SymbolMetrics, Double> value, Boolean highest, int digits) {
        List<SymbolMetrics> chosen = coins.stream().filter(m -> value.apply(m) != null).toList();
        if (highest != null) {
            Comparator<SymbolMetrics> order = Comparator.comparingDouble(value::apply);
            chosen = chosen.stream().filter(m -> highest ? value.apply(m) > 0 : value.apply(m) < 0).sorted(highest ? order.reversed() : order).limit(ROWS).toList();
        }
        return list(q, title, chosen.stream().map(m -> row(m, value.apply(m), digits)).toList());
    }

    private Answer pace(Question q, List<SymbolMetrics> traded) {
        return list(q, w("Where trading woke up", "Где проснулись торги"), traded.stream().filter(m -> m.surge() != null)
                .sorted(Comparator.comparingDouble(SymbolMetrics::surge).reversed()).limit(ROWS)
                .map(m -> new Row(m.symbol(), Text.price(m.price()), "×" + num(m.surge(), 1), "")).toList());
    }

    /** Pairs whose last hour is at least twice their usual one, the liveliest first. */
    private Answer waking(Question q, List<SymbolMetrics> traded, Liveness market) {
        List<SymbolMetrics> known = traded.stream().filter(m -> m.live() != null).toList();
        if (known.isEmpty()) {
            return general(q, w("There is nothing to compare with yet", "Сравнить пока не с чем"), List.of(w("Pulse needs half a day of trades to know what is usual for a coin.",
                    "Чтобы знать, что для монеты обычно, Pulse нужно полдня торгов.")), null);
        }
        List<Row> rows = known.stream().filter(Liveness::waking).sorted(Comparator.comparingDouble(SymbolMetrics::live).reversed()).limit(ROWS)
                .map(m -> new Row(m.symbol(), Text.price(m.price()), "×" + num(m.live(), 1), "")).toList();
        String title = rows.isEmpty() ? w("Nothing stands out right now", "Сейчас ничего не выделяется") : w("What is waking up right now", "Что сейчас оживает");
        List<Figure> figures = market == null ? List.of() : List.of(plain(w("The whole market", "Весь рынок"), "×" + num(market.times(), 1), mood(market)));
        return new Answer(null, q.topic(), title, List.of(howLively()), false, false, null, figures, null, null, List.of(), rows, null, marketNext(q.topic()));
    }

    private String howLively() {
        return w("The number compares the last hour with an ordinary hour of the same coin over the day before: ×2 means the price travelled twice as far. It does not say which way it goes next.",
                "Число сравнивает последний час с обычным часом той же монеты за сутки до него: ×2 значит, что цена прошла вдвое больше. Куда она двинется дальше, оно не говорит.");
    }

    private String livenessTitle(CoinFacts f) {
        Double live = f.m().live();
        if (live == null) {
            return w("Pulse does not know yet what is usual for " + f.coin(), f.coin() + ": Pulse пока не знает, что для неё обычно");
        }
        String times = "×" + num(live, 1);
        return live >= Liveness.WAKING_FROM ? w(f.coin() + " is waking up: " + times + " its usual hour", f.coin() + " оживает: " + times + " к обычному часу")
                : w(f.coin() + ": " + times + " its usual hour", f.coin() + ": " + times + " к обычному часу");
    }

    private String mood(Liveness l) {
        return switch (l.mood()) {
            case CALM -> w("calmer than a usual hour", "спокойнее обычного часа");
            case USUAL -> w("about a usual hour", "примерно обычный час");
            case LIVELY -> w("livelier than a usual hour", "живее обычного часа");
        };
    }

    private Answer list(Question q, String title, List<Row> rows) {
        String text = rows.isEmpty() ? w("There is nothing to list yet: Pulse needs an hour of trades.", "Показать пока нечего: нужен час торгов.")
                : w("Among coins that trade at least $5M a day.", "Среди монет с оборотом от $5 млн в сутки.");
        return new Answer(null, q.topic(), title, List.of(text), false, false, null, List.of(), null, null, List.of(), rows, null, marketNext(q.topic()));
    }

    private Row row(SymbolMetrics m, double value, int digits) {
        return new Row(m.symbol(), Text.price(m.price()), signed(value, digits), value > 0 ? "up" : value < 0 ? "down" : "");
    }

    private Answer general(Question q, String title, List<String> text, Odds odds) {
        return new Answer(null, q.topic(), title, text, false, false, null, List.of(), null, odds, List.of(), List.of(), null, marketNext(q.topic()));
    }

    // ---------- what to ask next ----------

    private List<String> next(Topic topic, String coin) {
        List<String> all = new ArrayList<>();
        offer(all, topic, Topic.WHY, w("Why is " + coin + " moving?", "Почему " + coin + " двигается?"));
        offer(all, topic, Topic.LEVELS, w("Large orders in " + coin, "Крупные заявки по " + coin));
        offer(all, topic, Topic.AFTER, w("What usually happens after a pump?", "Что обычно бывает после пампа?"));
        offer(all, topic, Topic.LIQUIDATIONS, w("Who was liquidated in " + coin + "?", "Кого ликвидировало в " + coin + "?"));
        offer(all, topic, Topic.FORECAST, w("Will " + coin + " go up?", "Вырастет ли " + coin + "?"));
        offer(all, topic, Topic.ALERT, w("Tell me when " + coin + " falls 5%", "Сообщи, если " + coin + " упадёт на 5%"));
        return all.stream().limit(4).toList();
    }

    private List<String> marketNext(Topic topic) {
        List<String> all = new ArrayList<>();
        offer(all, topic, Topic.OVERVIEW, w("What is happening on the market?", "Что происходит на рынке?"));
        offer(all, topic, Topic.WAKING, w("What is waking up right now?", "Что сейчас оживает?"));
        offer(all, topic, Topic.GAINERS, w("What is rising right now?", "Что сейчас растёт?"));
        offer(all, topic, Topic.LOSERS, w("What is falling right now?", "Что сейчас падает?"));
        offer(all, topic, Topic.VOLUME, w("Where is the volume?", "Где сейчас объём?"));
        offer(all, topic, Topic.LIQUIDATIONS, w("Who was liquidated?", "Кого ликвидировало?"));
        return all.stream().limit(4).toList();
    }

    private static void offer(List<String> all, Topic asked, Topic topic, String question) {
        if (asked != topic) {
            all.add(question);
        }
    }

    // ---------- words and numbers ----------

    private String w(String en, String russian) {
        return ru ? russian : en;
    }

    private String num(double v, int digits) {
        return Text.num(v, digits, ru);
    }

    private String signed(double v, int digits) {
        return Text.pct(v, digits, ru);
    }

    private String abs(double v, int digits) {
        return num(Math.abs(v), digits) + "%";
    }

    private String usd(double v) {
        return Text.usd(v, ru);
    }

    private String ago(long time, long now) {
        long minutes = Math.max(0, now - time) / 60_000;
        return minutes < 1 ? w("just now", "только что") : minutes < 60 ? w(minutes + " min ago", minutes + " мин назад")
                : w(minutes / 60 + " h ago", minutes / 60 + " ч назад");
    }
}
