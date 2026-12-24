package dev.pulse.telegram;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import dev.pulse.signal.Signal;

/** The bot's menu and its long texts: the greeting, the first message after a link, /help. */
final class BotTexts {

    /** Every command, for guessing what a mistyped one meant. */
    private static final List<String> COMMANDS = List.of("/start", "/stop", "/help", "/signals", "/on", "/off", "/threshold", "/mute", "/quiet",
            "/watch", "/unwatch", "/watchlist", "/scope", "/alert", "/alerts", "/unalert", "/last", "/why", "/ask", "/stats", "/status",
            "/digest", "/weekly", "/lang", "/invite", "/premium", "/paysupport", "/forget");

    /** What the menu button shows: the few everyone needs. The rest is in /help all. */
    static List<TelegramApi.Command> menu(boolean premium, boolean ru) {
        List<TelegramApi.Command> menu = new ArrayList<>(List.of(
                new TelegramApi.Command("last", w(ru, "What just happened on the market", "Что только что было на рынке")),
                new TelegramApi.Command("signals", w(ru, "How many signals to get", "Сколько сигналов присылать")),
                new TelegramApi.Command("watchlist", w(ru, "Your coins", "Твои монеты")),
                new TelegramApi.Command("alerts", w(ru, "Your price alerts", "Твои ценовые алерты")),
                new TelegramApi.Command("quiet", w(ru, "No signals at night", "Без сигналов ночью")),
                new TelegramApi.Command("mute", w(ru, "Pause for a while", "Пауза на время"))));
        if (premium) {
            menu.add(new TelegramApi.Command("premium", w(ru, "Premium in Telegram Stars", "Премиум в Telegram Stars")));
        }
        menu.add(new TelegramApi.Command("help", w(ru, "What I can do", "Что я умею")));
        menu.add(new TelegramApi.Command("stop", w(ru, "Stop signals", "Остановить сигналы")));
        return List.copyOf(menu);
    }

    private BotTexts() {
    }

    /**
     * The first message after /start.
     *
     * @param latest the last few signals, a line each; empty when there are none yet
     */
    static String welcome(boolean ru, String latest) {
        return w(ru, """
                <b>Pulse</b> watches every Binance USDT perpetual and writes when something sharp happens: \
                a fast rise or fall, liquidations. It shows what the market is doing, not where it goes next.
                """, """
                <b>Pulse</b> следит за всеми USDT-фьючерсами Binance и пишет, когда происходит что-то резкое: \
                быстрый рост или падение, ликвидации. Он показывает, что делает рынок, а не куда он пойдёт.
                """)
                + (latest.isEmpty() ? "" : w(ru, "\n<b>Latest on the market</b>, UTC", "\n<b>Последнее на рынке</b>, UTC") + latest + "\n")
                + w(ru, """

                Signals start now, calm to begin with: only strong moves and liquidations. The buttons change how many.

                You can also just write:
                <i>What's up with BTC?</i>
                <i>Tell me when ETH falls 5%</i>

                <i>Market data, not a forecast and not financial advice.</i>""", """

                Сигналы уже идут, для начала спокойно: только сильные движения и ликвидации. Кнопками можно изменить, сколько их будет.

                А ещё можно просто написать:
                <i>Что с BTC?</i>
                <i>Сообщи, если ETH упадёт на 5%</i>

                <i>Рыночные данные, не прогноз и не финансовый совет.</i>""");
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

    /** The short list; {@link #helpAll} has the rest. */
    static String help(boolean ru) {
        return w(ru, """
                <b>Pulse</b> shows what is happening on Binance futures as it happens. \
                It does not predict where the price goes.

                Just write:
                <i>What's up with BTC?</i>
                <i>Tell me when ETH falls 5%</i>

                Or use a command:
                /last - what just happened
                /signals - how many signals to get
                /watch BTC - add a coin, /scope watchlist - only your coins
                /alert BTC 85000 - a price alert, /alerts - all of them
                /quiet - no signals at night, /mute - a pause
                /stop - stop signals, /forget - delete your data

                Everything else: /help all

                <i>Market data, not a forecast and not financial advice.</i>""", """
                <b>Pulse</b> показывает, что происходит на фьючерсах Binance, в момент, когда это происходит. \
                Куда пойдёт цена, он не предсказывает.

                Просто напиши:
                <i>Что с BTC?</i>
                <i>Сообщи, если ETH упадёт на 5%</i>

                Или командой:
                /last: что только что было
                /signals: сколько сигналов присылать
                /watch BTC добавит монету, /scope watchlist оставит только твои
                /alert BTC 85000: ценовой алерт, /alerts: все алерты
                /quiet: без сигналов ночью, /mute: пауза
                /stop остановит сигналы, /forget удалит твои данные

                Всё остальное: /help all

                <i>Рыночные данные, не прогноз и не финансовый совет.</i>""");
    }

    /** An unknown command, with the one it was probably meant to be. */
    static String unknown(String command, boolean ru) {
        String near = COMMANDS.stream().filter(c -> distance(c, command) <= (command.length() > 5 ? 2 : 1))
                .min(Comparator.comparingInt(c -> distance(c, command))).orElse(null);
        return near == null
                ? w(ru, "Unknown command. /help lists what I understand, or just write your question.", "Не знаю такой команды. Что я умею: /help. А можно просто написать вопрос.")
                : w(ru, "Unknown command. Did you mean " + near + "?", "Не знаю такой команды. Может, " + near + "?");
    }

    /** Edits between two words (Levenshtein). */
    private static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            row[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int above = row[j];
                row[j] = Math.min(Math.min(row[j], row[j - 1]) + 1, diagonal + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diagonal = above;
            }
        }
        return row[b.length()];
    }

    static String helpAll(boolean ru) {
        if (ru) {
            return """
                    <b>Pulse</b> показывает, что происходит на фьючерсах Binance, в момент, когда это происходит. \
                    Куда пойдёт цена, он не предсказывает.

                    /signals: типы сигналов, вкл/выкл и пороги
                    /on <i>тип</i>, /off <i>тип</i>: например, /off funding, /on all
                    /threshold <i>тип значение</i>: например, /threshold pump 3, /threshold pump default
                    /mute <i>30m | 2h | 1d | off</i>: пауза
                    /quiet <i>23-8 | off</i>: часы без сигналов
                    /watch <i>тикер</i>, /unwatch <i>тикер</i>, /watchlist
                    /scope <i>all | watchlist</i>: по каким парам присылать сигналы
                    /alert <i>тикер цена</i>: сообщить один раз, когда цена дойдёт, например /alert BTC 85000
                    /alerts, /unalert <i>номер | тикер</i>: твои ценовые алерты
                    /last <i>[n]</i>: последние сигналы
                    <i>Что с BTC?</i> Вопрос можно задать обычными словами, без команды
                    <i>Сообщи, если ETH упадёт на 5%</i>: алерт тоже
                    /why <i>тикер</i>: последнее событие монеты простыми словами
                    /stats <i>[дни]</i>: что делала цена после каждого вида сигнала
                    /status: что скринер видит прямо сейчас
                    /digest: сутки: самые резкие движения, ликвидации, стены
                    /weekly <i>on | off</i>: итог недели по избранному по понедельникам
                    /lang <i>ru | en</i>: язык бота
                    /invite: ссылка, чтобы позвать друга
                    /paysupport <i>вопрос</i>: про оплату
                    /stop, /start: остановить и вернуть сигналы, настройки сохранятся
                    /forget: удалить всё, что я о тебе храню

                    <i>Рыночные данные, не прогноз и не финансовый совет.</i>""";
        }
        return """
                <b>Pulse</b> shows what is happening on Binance futures as it happens. \
                It does not predict where the price goes.

                /signals - signal types, on/off and thresholds
                /on <i>type</i>, /off <i>type</i> - e.g. /off funding, /on all
                /threshold <i>type value</i> - e.g. /threshold pump 3, /threshold pump default
                /mute <i>30m | 2h | 1d | off</i> - pause delivery
                /quiet <i>23-8 | off</i> - hours without signals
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
                /paysupport <i>question</i> - about a payment
                /stop, /start - stop signals and bring them back, settings are kept
                /forget - delete everything I keep about you

                <i>Market data, not a forecast and not financial advice.</i>""";
    }

    /** English or Russian, whichever the person reads. */
    static String w(boolean ru, String en, String russian) {
        return ru ? russian : en;
    }
}
