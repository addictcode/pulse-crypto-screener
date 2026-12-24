package dev.pulse.telegram;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.pulse.account.AccountService;
import dev.pulse.account.UserAccount;
import dev.pulse.config.PulseProperties;
import dev.pulse.visit.FunnelStep;
import dev.pulse.visit.VisitLog;
import dev.pulse.visit.VisitSource;
import lombok.extern.slf4j.Slf4j;

/**
 * What the bot does with an incoming update: who is served, /start and its links, the commands
 * about the chat itself, buttons. Commands about the market and the person's settings are in
 * {@link BotCommands}, payments in {@link BotPayments}.
 */
@Slf4j
final class BotUpdates {

    /** Commands one chat may send a minute before the bot stops answering it for a while. */
    static final int COMMANDS_PER_MINUTE = 20;

    /** A link from a coin's page, t.me/<bot>?start=coin-BTC: start puts that coin on the watchlist. */
    static final String COIN_LINK = "coin-";
    /** A link from an answer on the site, ?start=alert-BTC-80912_5: start sets that price alert. */
    /** Commands that change what signals come: whoever gets none is told so. */
    private static final Set<String> ABOUT_SIGNALS = Set.of("/on", "/off", "/threshold", "/watch", "/scope");
    private static final Pattern ALERT_LINK = Pattern.compile("alert-([A-Za-z0-9]{1,30})-(\\d{1,15}(?:_\\d{1,15})?)");

    private final PulseProperties.Telegram config;
    private final AccountService accounts;
    private final VisitLog visits;
    private final BotCommands commands;
    private final BotPayments payments;
    private final BotForget forget;
    private final QuietCommands quiet;
    private final BotDigest digest;
    private final BotReplies replies;
    private final TelegramApi api;
    private final Supplier<String> username;
    private final Set<Long> toldPrivate = ConcurrentHashMap.newKeySet();
    private final Map<Long, long[]> commandCounts = new HashMap<>();

    /** @param username the bot's own name, empty until Telegram has told it */
    BotUpdates(PulseProperties.Telegram config, AccountService accounts, VisitLog visits, BotCommands commands, BotPayments payments,
               BotForget forget, BotDigest digest, BotReplies replies, TelegramApi api, Supplier<String> username) {
        this.config = config;
        this.accounts = accounts;
        this.visits = visits;
        this.commands = commands;
        this.payments = payments;
        this.forget = forget;
        this.quiet = new QuietCommands(accounts);
        this.digest = digest;
        this.replies = replies;
        this.api = api;
        this.username = username;
    }

    void handle(TelegramUpdate update, long now) {
        long chat = update.chatId();
        boolean owner = replies.isOwner(chat);
        if (update.preCheckout() != null) {
            payments.answerPreCheckout(update.preCheckout(), config.open() || owner);
            return;
        }
        if (update.payment() != null) {
            payments.accept(chat, update.payment(), false);
            return;
        }
        if (update.refund() != null) {
            payments.accept(chat, update.refund(), true);
            return;
        }
        if (update.callback() != null) {
            if ((owner || config.open()) && chat > 0) {
                onButton(chat, update);
            }
            return;
        }
        if (update.text() == null) {
            return;
        }
        if (!owner && !config.open()) {
            if (config.ownerChatId() == null) {
                log.info("Telegram: message from chat {} (@{}) while no owner is configured", chat, update.username());
                replies.send(chat, "Your chat id is <code>" + chat + "</code>.\n"
                        + "Set PULSE_TELEGRAM_OWNER_CHAT_ID to it and restart Pulse to make this your bot.");
            } else if (toldPrivate.add(chat)) {
                log.info("Telegram: ignoring chat {} (@{}), not the owner", chat, update.username());
                replies.send(chat, "This is a private bot.");
            }
            return;
        }
        // groups and channels have negative ids; signals are personal, so only private chats
        if (chat < 0 || !owner && !allowCommand(chat, now, update)) {
            return;
        }
        try {
            command(chat, owner, update);
        } catch (RuntimeException e) {
            log.warn("Telegram: a message failed: {}", api.redact(String.valueOf(e.getMessage())));
            replies.send(chat, sorry(update.russian()));
        }
    }

    private static String sorry(boolean ru) {
        return ru ? "Не получилось, это сбой у меня. Попробуй ещё раз через минуту." : "That did not work, the fault is mine. Try again in a minute.";
    }

    /** Who is writing. Someone new who skipped /start gets the calm settings and no signals yet. */
    private long person(long chat) {
        if (!accounts.known(chat)) {
            long id = accounts.visitor(chat).getId();
            Presets.CALM.apply(accounts, id);
            return id;
        }
        return accounts.visitor(chat).getId();
    }

    /** A message with text from someone the bot serves. */
    private void command(long chat, boolean owner, TelegramUpdate update) {
        String[] words = update.text().trim().split("\\s+");
        String command = words[0].toLowerCase(Locale.ROOT).replaceFirst("@.*$", "");
        String arg = words.length > 1 ? words[1].toLowerCase(Locale.ROOT) : null;
        if (command.equals("/start")) {
            start(chat, update, words.length > 1 ? words[1] : null);
            return;
        }
        boolean ru = russian(chat, update);
        if (command.equals("/forget")) {
            BotForget.Question question = forget.ask(chat, ru);
            if (question.confirm()) {
                replies.withButtons(chat, question.text(), BotForget.buttons(ru));
            } else {
                replies.send(chat, question.text());
            }
            return;
        }
        if (owner && command.equals("/refund")) {
            payments.askRefund(chat, words.length > 1 ? words[1] : null, ru);
            return;
        }
        long userId = person(chat);
        if (command.equals("/quiet")) {
            QuietCommands.Reply reply = quiet.handle(userId, arg, Instant.now(), ru);
            replies.withButtons(chat, reply.text(), reply.buttons());
            return;
        }
        if (command.equals("/lang")) {
            if (!"ru".equals(arg) && !"en".equals(arg)) {
                replies.send(chat, ru ? "Так: /lang ru или /lang en." : "Use /lang en or /lang ru.");
                return;
            }
            accounts.setLang(chat, arg);
            replies.send(chat, "ru".equals(arg) ? "Теперь по-русски: ответы, сигналы и итоги." : "English from now on: replies, signals and summaries.");
            return;
        }
        if (command.equals("/signals")) {
            replies.withButtons(chat, commands.handle(userId, "/signals", ru) + off(chat, ru), presetButtons(ru));
            return;
        }
        if (command.equals("/mute") && arg == null) {
            replies.withButtons(chat, ru ? "На сколько поставить сигналы на паузу?" : "Pause signals for how long?", muteButtons(ru));
            return;
        }
        if (command.equals("/weekly")) {
            if (!"on".equals(arg) && !"off".equals(arg)) {
                replies.send(chat, ru ? "Так: /weekly on или /weekly off." : "Use /weekly on or /weekly off.");
                return;
            }
            accounts.setWeekly(chat, "on".equals(arg));
            replies.send(chat, "on".equals(arg) ? (ru ? "Итог недели будет приходить по понедельникам." : "The week's summary comes on Mondays.")
                    : (ru ? "Итог недели больше не придёт. /weekly on вернёт." : "No more weekly summaries. /weekly on brings them back."));
            return;
        }
        if (command.equals("/invite")) {
            replies.send(chat, invite(ru));
            return;
        }
        if (command.equals("/premium")) {
            payments.offer(chat, ru);
            return;
        }
        if (command.equals("/paysupport")) {
            payments.support(chat, update, ru);
            return;
        }
        if (command.equals("/digest")) {
            replies.send(chat, digest.text(ru || words.length > 1 && words[1].equalsIgnoreCase("ru")));
            return;
        }
        if (owner && command.equals("/visits")) {
            replies.send(chat, visitReport(words.length > 1 ? words[1] : null));
            return;
        }
        if (command.equals("/stop")) {
            accounts.unsubscribe(chat);
            replies.send(chat, ru ? "Остановлено. Настройки сохранены, /start включит сигналы снова."
                    : "Stopped. Your settings are kept; /start turns signals back on.");
            return;
        }
        if (!BotCommands.slow(update.text())) {
            replies.send(chat, commands.handle(userId, update.text(), ru) + (ABOUT_SIGNALS.contains(command) ? off(chat, ru) : ""));
            return;
        }
        // the model may take half a minute, and a payment waiting in the same queue has ten seconds
        Thread.ofVirtual().name("bot-question").start(() -> {
            try {
                replies.send(chat, commands.handle(userId, update.text(), ru));
            } catch (RuntimeException e) {
                log.warn("Telegram: a question failed: {}", api.redact(String.valueOf(e.getMessage())));
                replies.send(chat, sorry(ru));
            }
        });
    }

    /**
     * /start: subscribes, counts where the person came from, and greets. A brand new chat starts on
     * the calm preset and gets the language of its Telegram app until it says otherwise with /lang.
     */
    private void start(long chat, TelegramUpdate update, String source) {
        // someone who only looked around before has no language yet: for them this is the first start too
        boolean brandNew = accounts.find(chat).map(user -> !user.isSubscribed() && user.getLang() == null).orElse(true);
        boolean fresh = accounts.subscribe(chat);
        if (fresh) {
            // t.me/<bot>?start=site arrives as "/start site": the last step of the funnel
            visits.count(LocalDate.now(ZoneOffset.UTC), FunnelStep.BOT_START, VisitSource.of(coinLink(source) == null && !(source != null && source.startsWith("alert-")) ? source : "site"));
        }
        Matcher alert = source == null ? null : ALERT_LINK.matcher(source);
        boolean forAlert = alert != null && alert.matches();
        if (brandNew) {
            accounts.setLang(chat, update.russian() ? "ru" : "en");
            if (coinLink(source) == null) {
                Presets.CALM.apply(accounts, accounts.telegramUser(chat).getId());
            }
        }
        boolean ru = russian(chat, update);
        if ("premium".equals(source)) {
            // the button of /premium/ on the site: the price and the invoice at once
            payments.offer(chat, ru);
            return;
        }
        if (forAlert) {
            long userId = accounts.telegramUser(chat).getId();
            replies.send(chat, commands.handle(userId, "/alert " + alert.group(1) + " " + alert.group(2).replace('_', '.'), ru));
            if (brandNew) {
                // asked for one alert, not for the whole market's signals
                accounts.setWatchlistOnly(userId, true);
                replies.send(chat, BotTexts.welcomeToAlert(ru));
            }
            return;
        }
        String coin = coinLink(source);
        if (coin != null) {
            long userId = accounts.telegramUser(chat).getId();
            replies.send(chat, commands.handle(userId, "/watch " + coin, ru));
            if (!brandNew) {
                return;
            }
            // whoever pressed "follow BTC" wants BTC, all of it, and not the rest of the market
            if (!accounts.watchlistOf(userId).isEmpty()) {
                accounts.setWatchlistOnly(userId, true);
                replies.send(chat, BotTexts.welcomeToCoin(ru));
                return;
            }
            Presets.CALM.apply(accounts, userId);
        }
        List<List<TelegramApi.Button>> buttons = new ArrayList<>(presetButtons(ru));
        buttons.add(List.of(new TelegramApi.Button(ru ? "Тихо ночью" : "Quiet at night", "quiet:ask")));
        // the market itself in the first message: something to read before anything is pressed
        replies.withButtons(chat, (fresh ? "" : ru ? "С возвращением.\n\n" : "Welcome back.\n\n") + BotTexts.welcome(ru, commands.latest(ru)), buttons);
    }

    /** Said after a change of what to receive, when nothing is received at all. */
    private String off(long chat, boolean ru) {
        return accounts.find(chat).filter(UserAccount::isSubscribed).isPresent() ? ""
                : ru ? "\n\nСигналы сейчас выключены, /start включит." : "\n\nSignals are off now; /start turns them on.";
    }

    /** The coin a /start link names, or null when it names none. */
    static String coinLink(String source) {
        return source != null && source.startsWith(COIN_LINK) && source.length() > COIN_LINK.length()
                ? source.substring(COIN_LINK.length()) : null;
    }

    /** The person's language: the one they chose or were given at /start, else their Telegram app's. */
    private boolean russian(long chat, TelegramUpdate update) {
        String lang = accounts.find(chat).map(UserAccount::getLang).orElse(null);
        return lang == null ? update.russian() : "ru".equals(lang);
    }

    static List<List<TelegramApi.Button>> presetButtons(boolean ru) {
        return List.of(java.util.Arrays.stream(Presets.values())
                .map(p -> new TelegramApi.Button(ru ? p.ru : p.en, "preset:" + p.key)).toList());
    }

    static List<List<TelegramApi.Button>> muteButtons(boolean ru) {
        return List.of(
                List.of(new TelegramApi.Button(ru ? "30 мин" : "30 min", "mute:30m"), new TelegramApi.Button(ru ? "1 час" : "1 hour", "mute:1h"),
                        new TelegramApi.Button(ru ? "4 часа" : "4 hours", "mute:4h")),
                List.of(new TelegramApi.Button(ru ? "До завтра" : "A day", "mute:1d"), new TelegramApi.Button(ru ? "Снять паузу" : "Unmute", "mute:off")));
    }

    /** A pressed button: a preset or a pause, applied, and the same message updated in place. */
    private void onButton(long chat, TelegramUpdate update) {
        TelegramUpdate.Callback press = update.callback();
        boolean ru = russian(chat, update);
        String data = press.data();
        String note = null;
        try {
            if (data.startsWith("forget:")) {
                boolean yes = data.equals("forget:yes");
                if (yes) {
                    forget.delete(chat).ifPresent(commands::forget);
                }
                api.editMessage(chat, press.messageId(), yes ? forget.deleted(chat, ru)
                        : ru ? "Ничего не удалено, всё как было." : "Nothing was deleted, all as it was.", List.of());
            } else if (data.startsWith("refund:")) {
                if (replies.isOwner(chat)) {
                    api.editMessage(chat, press.messageId(), payments.refund(data.substring(7), ru), List.of());
                }
            } else if (data.equals("quiet:ask")) {
                QuietCommands.Reply reply = quiet.handle(person(chat), null, Instant.now(), ru);
                replies.withButtons(chat, reply.text(), reply.buttons());
            } else if (data.startsWith("quiet:")) {
                api.editMessage(chat, press.messageId(), quiet.choose(person(chat), data.substring(6), ru), List.of());
            } else if (data.startsWith("preset:")) {
                long userId = person(chat);
                Presets preset = Presets.fromKey(data.substring(7)).orElseThrow();
                preset.apply(accounts, userId);
                note = (ru ? "Пресет: " + preset.ru : "Preset: " + preset.en);
                api.editMessage(chat, press.messageId(), commands.handle(userId, "/signals", ru) + off(chat, ru), presetButtons(ru));
            } else if (data.startsWith("mute:")) {
                String answer = commands.mute(person(chat), data.substring(5), ru);
                note = answer;
                api.editMessage(chat, press.messageId(), answer, muteButtons(ru));
            }
        } catch (RuntimeException e) {
            log.warn("Telegram: button {} failed: {}", data, api.redact(String.valueOf(e.getMessage())));
            note = sorry(ru);
        }
        try {
            api.answerCallback(press.id(), note);
        } catch (RuntimeException e) {
            log.warn("Telegram: callback answer failed: {}", api.redact(e.getMessage()));
        }
    }

    /** A link to the bot that counts who came by invitation: only the count, no rewards and no names. */
    private String invite(boolean ru) {
        String name = username.get();
        if (name.isEmpty()) {
            return ru ? "Ссылка появится, когда бот узнает своё имя. Попробуй через минуту." : "The link needs the bot's name; try again in a minute.";
        }
        String link = "https://t.me/" + name + "?start=invite";
        return ru ? "Позови друга этой ссылкой:\n" + link + "\n\nПо ней видно только, сколько людей пришло по приглашению: ни наград, ни имён."
                : "Bring a friend with this link:\n" + link + "\n\nIt only counts how many came by invitation: no rewards, no names.";
    }

    /** The site funnel, for the owner only: everyone else gets "unknown command" like for any typo. */
    private String visitReport(String arg) {
        int days = VisitReport.days(arg);
        return VisitReport.format(visits.since(VisitReport.from(LocalDate.now(ZoneOffset.UTC), days)), days);
    }

    /** Keeps one chat from hogging the bot: a script sending commands nonstop gets ignored. */
    private boolean allowCommand(long chat, long now, TelegramUpdate update) {
        synchronized (commandCounts) {
            if (commandCounts.size() > 10_000) {
                commandCounts.values().removeIf(c -> now - c[0] >= 60_000);
            }
            long[] window = commandCounts.computeIfAbsent(chat, k -> new long[] {now, 0});
            if (now - window[0] >= 60_000) {
                window[0] = now;
                window[1] = 0;
            }
            if (++window[1] == COMMANDS_PER_MINUTE + 1) {
                replies.send(chat, update.russian() ? "Слишком много сообщений подряд. Отвечу снова через минуту." : "Too many messages in a row. I will answer again in a minute.");
            }
            return window[1] <= COMMANDS_PER_MINUTE;
        }
    }
}
