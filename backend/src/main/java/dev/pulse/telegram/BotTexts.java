package dev.pulse.telegram;

import java.util.ArrayList;
import java.util.List;

import dev.pulse.signal.Signal;

/** The bot's menu and its long texts: the greeting, the first message after a link, /help. */
final class BotTexts {

    static final List<TelegramApi.Command> MENU = List.of(
            new TelegramApi.Command("signals", "Signal types, on/off and thresholds"),
            new TelegramApi.Command("last", "Latest signals"),
            new TelegramApi.Command("ask", "Ask about a coin in plain words: what's up with SOL?"),
            new TelegramApi.Command("why", "A coin's latest event in plain words: /why BTC"),
            new TelegramApi.Command("stats", "What the price did after each kind of signal"),
            new TelegramApi.Command("status", "What the screener sees right now"),
            new TelegramApi.Command("digest", "The last 24 hours: sharpest moves, liquidations, walls"),
            new TelegramApi.Command("alerts", "Your price alerts; set one with /alert BTC 85000"),
            new TelegramApi.Command("mute", "Pause signals: /mute 1h, /mute off"),
            new TelegramApi.Command("watchlist", "Your watchlist"),
            new TelegramApi.Command("lang", "Language: /lang en, /lang ru"),
            new TelegramApi.Command("invite", "A link to bring a friend"),
            new TelegramApi.Command("help", "All commands"),
            new TelegramApi.Command("stop", "Stop signals; /start brings them back"));

    /** The menu, with /premium only while premium is on sale. */
    static List<TelegramApi.Command> menu(boolean premium) {
        if (!premium) {
            return MENU;
        }
        List<TelegramApi.Command> withPremium = new ArrayList<>(MENU);
        withPremium.add(withPremium.size() - 2, new TelegramApi.Command("premium", "Premium in Telegram Stars"));
        return List.copyOf(withPremium);
    }

    private BotTexts() {
    }

    /** The first message after /start, in Russian when {@code ru}. */
    static String welcome(boolean ru) {
        if (ru) {
            return """
                    <b>Pulse</b> следит за всеми USDT-фьючерсами Binance и пишет в ту же минуту, когда что-то \
                    происходит: памп или дамп, всплеск объёма, скачок открытого интереса, ликвидации, крайний \
                    фандинг, цена у крупной стены в стакане. Ты видишь это сразу, раньше, чем заметил бы сам.

                    Pulse показывает, что делает рынок, а не куда он пойдёт: честная статистика — в /stats.

                    Сигналы уже идут — для начала спокойно: только сильные пампы, дампы и ликвидации. Настрой их под себя:
                    /signals — какие типы получать и с какого размера, кнопками
                    /watch WIF и /scope watchlist — только твои пары
                    /alert BTC 85000 — разовый ценовой алерт
                    /stats — что делала цена после каждого вида сигнала
                    /stop — пауза для всего

                    <i>Рыночные данные, не прогноз и не финансовый совет.</i>""";
        }
        return """
                <b>Pulse</b> watches every Binance USDT perpetual and tells you the moment something happens: \
                a pump or dump, a volume spike, open interest jumping, liquidations, extreme funding, \
                the price reaching a big order book wall. You see it as it happens, before you would notice it yourself.

                Pulse shows what the market is doing, not where it goes next: /stats has the honest record.

                Signals start now, calm to begin with: only strong pumps, dumps and liquidations. Make them yours:
                /signals - which types you get and from what size, with buttons
                /watch WIF and /scope watchlist - only your pairs
                /alert BTC 85000 - a one-off price alert
                /stats - what the price did after each kind of signal
                /stop - pause everything

                <i>Market data, not a forecast and not financial advice.</i>""";
    }

    /** The first message to someone who came for one coin. */
    static String welcomeToCoin(boolean ru) {
        return w(ru, """
                I will write when something sharp happens to it: a fast move, a burst of volume, liquidations.

                /watch ETH - add one more coin
                /scope all - the whole market instead
                What's up with BTC? - just ask, in plain words
                /stop - pause everything

                <i>Market data, not a forecast and not financial advice.</i>""", """
                Напишу, когда с ней произойдёт что-то резкое: быстрое движение, всплеск объёма, ликвидации.

                /watch ETH добавит ещё одну монету
                /scope all включит весь рынок
                Что с BTC? Просто спроси обычными словами
                /stop поставит всё на паузу

                <i>Рыночные данные, не прогноз и не финансовый совет.</i>""");
    }

    /** The first message to someone who came for one price alert. */
    static String welcomeToAlert(boolean ru) {
        return w(ru, """
                That is all I will send you. If you want more:

                /watch BTC - sharp events of a coin
                /scope all - signals of the whole market
                What's up with BTC? - just ask, in plain words

                <i>Market data, not a forecast and not financial advice.</i>""", """
                Больше ничего присылать не буду. Если захочешь ещё:

                /watch BTC пришлёт резкие события монеты
                /scope all включит сигналы по всему рынку
                Что с BTC? Просто спроси обычными словами

                <i>Рыночные данные, не прогноз и не финансовый совет.</i>""");
    }

    static String help(boolean ru) {
        if (ru) {
            return """
                    <b>Pulse</b> показывает, что происходит на фьючерсах Binance, в момент, когда это происходит. \
                    Куда пойдёт цена, он не предсказывает.

                    /signals — типы сигналов, вкл/выкл и пороги
                    /on <i>тип</i>, /off <i>тип</i> — например, /off funding, /on all
                    /threshold <i>тип значение</i> — например, /threshold pump 3, /threshold pump default
                    /mute <i>30m | 2h | 1d | off</i> — пауза
                    /watch <i>тикер</i>, /unwatch <i>тикер</i>, /watchlist
                    /scope <i>all | watchlist</i> — по каким парам присылать сигналы
                    /alert <i>тикер цена</i> — сообщить один раз, когда цена дойдёт, например /alert BTC 85000
                    /alerts, /unalert <i>номер | тикер</i> — твои ценовые алерты
                    /last <i>[n]</i> — последние сигналы
                    <i>Что с BTC?</i> Вопрос можно задать обычными словами, без команды
                    <i>Сообщи, если ETH упадёт на 5%</i>: алерт тоже
                    /why <i>тикер</i> — последнее событие монеты простыми словами
                    /stats <i>[дни]</i> — что делала цена после каждого вида сигнала
                    /status — что скринер видит прямо сейчас
                    /digest — сутки: самые резкие движения, ликвидации, стены
                    /weekly <i>on | off</i> — итог недели по избранному по понедельникам
                    /lang <i>ru | en</i> — язык бота
                    /invite — ссылка, чтобы позвать друга
                    /stop, /start — пауза и возобновление

                    <i>Рыночные данные, не прогноз и не финансовый совет.</i>""";
        }
        return """
                <b>Pulse</b> shows what is happening on Binance futures as it happens. \
                It does not predict where the price goes.

                /signals - signal types, on/off and thresholds
                /on <i>type</i>, /off <i>type</i> - e.g. /off funding, /on all
                /threshold <i>type value</i> - e.g. /threshold pump 3, /threshold pump default
                /mute <i>30m | 2h | 1d | off</i> - pause delivery
                /watch <i>symbol</i>, /unwatch <i>symbol</i>, /watchlist
                /scope <i>all | watchlist</i> - which symbols you get signals for
                /alert <i>symbol price</i> - tell me once when the price gets there, e.g. /alert BTC 85000
                /alerts, /unalert <i>number | symbol</i> - your price alerts
                /last <i>[n]</i> - latest signals
                <i>What's up with BTC?</i> Ask in plain words, no command needed
                <i>Tell me when ETH falls 5%</i>: alerts work the same way
                /why <i>symbol</i> - the coin's latest event in plain words
                /stats <i>[days]</i> - what the price did after each kind of signal
                /status - what the screener sees right now
                /digest - the last 24 hours: sharpest moves, liquidations, largest walls
                /weekly <i>on | off</i> - a summary of your watchlist's week, on Mondays
                /lang <i>en | ru</i> - the bot's language
                /invite - a link to bring a friend
                /stop, /start - pause and resume signals

                <i>Market data, not a forecast and not financial advice.</i>""";
    }

    /** English or Russian, whichever the person reads. */
    static String w(boolean ru, String en, String russian) {
        return ru ? russian : en;
    }
}
