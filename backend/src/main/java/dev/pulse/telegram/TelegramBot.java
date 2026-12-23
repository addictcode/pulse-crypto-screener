package dev.pulse.telegram;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import dev.pulse.ask.AskService;
import dev.pulse.explain.ExplainService;
import dev.pulse.account.AccountService;
import dev.pulse.account.DeliverySettings;
import dev.pulse.alert.AlertFired;
import dev.pulse.alert.AlertService;
import dev.pulse.config.OwnerNotice;
import dev.pulse.config.PulseProperties;
import dev.pulse.depth.DensityScanner;
import dev.pulse.depth.OrderBookStore;
import dev.pulse.market.MarketStore;
import dev.pulse.premium.PremiumProperties;
import dev.pulse.premium.PremiumService;
import dev.pulse.setup.SetupClosed;
import dev.pulse.setup.SetupOpened;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalFired;
import dev.pulse.signal.SignalHistory;
import dev.pulse.visit.FunnelStep;
import dev.pulse.visit.VisitLog;
import dev.pulse.visit.VisitSource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The Telegram bot, and the public channel it posts to.
 * <p>
 * Closed (the default), it answers only its owner. Open, anyone can /start it and gets signals
 * with their own settings; /stop or blocking the bot ends that. The owner alone also gets Pulse
 * Setups. Until an owner chat id is configured, a closed bot tells whoever writes to it their own
 * chat id (and nothing else), which is how the owner finds theirs.
 * <p>
 * The channel, when configured, is the free showcase: strong signals only, a few minutes late.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "pulse.telegram", name = "enabled", havingValue = "true")
class TelegramBot {

    /** Commands one chat may send a minute before the bot stops answering it for a while. */
    static final int COMMANDS_PER_MINUTE = 20;
    private static final long CHANNEL_TICK_MS = 15_000;
    private static final java.time.format.DateTimeFormatter DAY =
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private static final java.time.format.DateTimeFormatter DAY_RU =
            java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT).withZone(ZoneOffset.UTC);
    /** A link from a coin's page, t.me/<bot>?start=coin-BTC: start puts that coin on the watchlist. */
    static final String COIN_LINK = "coin-";
    /** A link from an answer on the site, ?start=alert-BTC-80912_5: start sets that price alert. */
    private static final Pattern ALERT_LINK = Pattern.compile("alert-([A-Za-z0-9]{1,30})-(\\d{1,15}(?:_\\d{1,15})?)");

    private final PulseProperties.Telegram config;
    private final AccountService accounts;
    private final MarketStore market;
    private final BotCommands commands;
    private final Set<Long> toldPrivate = ConcurrentHashMap.newKeySet();
    private final Map<Long, long[]> commandCounts = new HashMap<>();
    private final ChannelFeed channel;
    private final VisitLog visits;
    private final TelegramLinks links;
    private final SignalHistory history;
    private final DensityScanner density;
    private final DigestLog digests;
    private volatile LocalDate digestPostedFor;
    /** After a digest that could not be posted: not again before this moment. */
    private volatile ZonedDateTime digestRetryAt;
    /** Charges the owner has been told about, so a long outage is one message and not one per attempt. */
    private final Set<String> unrecorded = ConcurrentHashMap.newKeySet();
    private final PremiumService premium;
    private final ExplainService explain;
    /** Mondays at this hour (UTC) every subscriber gets their week; negative: never. */
    private final int weeklyHour;

    private TelegramApi api;
    private TelegramSender sender;
    private String username = "";
    private volatile boolean running;

    TelegramBot(PulseProperties properties, AccountService accounts, SignalHistory history, MarketStore market,
                OrderBookStore books, DensityScanner density, AlertService alerts, VisitLog visits, TelegramLinks links,
                PremiumService premium, ExplainService explain, AskService ask, DigestLog digests, @Value("${pulse.telegram.weekly-hour:9}") int weeklyHour) {
        this.premium = premium;
        this.digests = digests;
        this.explain = explain;
        this.weeklyHour = weeklyHour;
        this.config = properties.telegram();
        this.visits = visits;
        this.links = links;
        this.history = history;
        this.density = density;
        this.accounts = accounts;
        this.market = market;
        this.commands = new BotCommands(accounts, history, market, books, density, alerts, premium, explain, ask);
        this.channel = config.hasChannel()
                ? new ChannelFeed(config.channelDelay(), config.channelPerHour(), config.channelStrength())
                : null;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (config.token() == null || config.token().isBlank()) {
            log.error("Telegram: enabled but PULSE_TELEGRAM_TOKEN is empty, bot not started");
            return;
        }
        api = new TelegramApi(config.apiUrl(), config.token());
        sender = new TelegramSender(api, accounts::unsubscribe);
        running = true;
        if (config.ownerChatId() != null) {
            accounts.telegramUser(config.ownerChatId());
        } else if (!config.open()) {
            log.warn("Telegram: no owner chat id yet; message the bot and it will tell you yours");
        }
        try {
            api.setMyCommands(BotCommands.menu(premium.enabled()));
            username = api.username();
            links.reported(username);
        } catch (RuntimeException e) {
            log.warn("Telegram: could not set up the bot profile: {}", api.redact(e.getMessage()));
        }
        sender.start();
        Thread.ofVirtual().name("telegram-poll").start(this::poll);
        if (weeklyHour >= 0) {
            Thread.ofVirtual().name("telegram-weekly").start(this::weeklyLoop);
        }
        if (channel != null) {
            Thread.ofVirtual().name("telegram-channel").start(this::postToChannel);
            if (config.digestHour() != null) {
                Thread.ofVirtual().name("telegram-digest").start(this::digestLoop);
            }
        }
        log.info("Telegram: bot @{} started, {}{}", username, config.open() ? "open to everyone" : "owner only",
                channel == null ? "" : ", channel " + config.channel());
    }

    /** Delivery: hand each fired signal to the sender for every recipient who wants it. */
    @EventListener
    void onSignal(SignalFired event) {
        if (!running) {
            return;
        }
        if (channel != null) {
            channel.offer(event.signal());
        }
        Instant now = Instant.now();
        for (DeliverySettings recipient : accounts.telegramRecipients()) {
            // a closed bot serves only the owner, even if other chats are still in the table
            if ((config.open() || isOwner(recipient.telegramChatId())) && recipient.wants(event.signal(), now)) {
                sender.enqueue(recipient.telegramChatId(), event.signal(), recipient.russian(false));
            }
        }
    }

    /** A price alert goes out at once, on its own thread: it is rare and must not wait behind a digest. */
    @EventListener
    void onAlert(AlertFired event) {
        if (!running) {
            return;
        }
        DeliverySettings settings = accounts.settings(event.alert().userId());
        Long chat = settings.telegramChatId();
        if (chat != null && (config.open() || isOwner(chat))) {
            Thread.ofVirtual().name("telegram-alert").start(() -> sender.deliver(chat, TelegramFormat.alert(event, settings.russian(false))));
        }
    }

    @EventListener
    void onSetupOpened(SetupOpened event) {
        tellOwner("telegram-setup", TelegramFormat.setupOpened(event.trade()));
    }

    @EventListener
    void onSetupClosed(SetupClosed event) {
        tellOwner("telegram-setup", TelegramFormat.setupClosed(event.trade()));
    }

    @EventListener
    void onOwnerNotice(OwnerNotice notice) {
        tellOwner("telegram-notice", TelegramFormat.escape(notice.text()));
    }

    private void tellOwner(String thread, String text) {
        Long owner = config.ownerChatId();
        if (running && owner != null) {
            Thread.ofVirtual().name(thread).start(() -> reply(owner, text));
        }
    }

    private boolean isOwner(Long chatId) {
        return chatId != null && chatId.equals(config.ownerChatId());
    }

    private void poll() {
        long offset = 0;
        int failures = 0;
        while (running) {
            try {
                List<TelegramUpdate> updates = api.getUpdates(offset);
                failures = 0;
                for (TelegramUpdate update : updates) {
                    if (update.payment() == null) {
                        offset = update.updateId() + 1;
                    }
                    handle(update, System.currentTimeMillis());
                    // the Stars are taken already: until the payment is recorded Telegram has to keep it for us
                    offset = update.updateId() + 1;
                }
            } catch (RuntimeException e) {
                long backoff = Math.min(60_000, 1_000L << Math.min(failures++, 6));
                log.warn("Telegram: polling failed ({}), retrying in {} s", api.redact(e.getMessage()), backoff / 1000);
                sleep(backoff);
            }
        }
    }

    private void handle(TelegramUpdate update, long now) {
        long chat = update.chatId();
        boolean owner = isOwner(chat);
        if (update.preCheckout() != null) {
            answerPreCheckout(update.preCheckout(), config.open() || owner);
            return;
        }
        if (update.payment() != null) {
            onPayment(chat, update.payment());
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
                reply(chat, "Your chat id is <code>" + chat + "</code>.\n"
                        + "Set PULSE_TELEGRAM_OWNER_CHAT_ID to it and restart Pulse to make this your bot.");
            } else if (toldPrivate.add(chat)) {
                log.info("Telegram: ignoring chat {} (@{}), not the owner", chat, update.username());
                reply(chat, "This is a private bot.");
            }
            return;
        }
        // groups and channels have negative ids; signals are personal, so only private chats
        if (chat < 0 || !owner && !allowCommand(chat, now)) {
            return;
        }
        String[] words = update.text().trim().split("\\s+");
        String command = words[0].toLowerCase(Locale.ROOT).replaceFirst("@.*$", "");
        String arg = words.length > 1 ? words[1].toLowerCase(Locale.ROOT) : null;
        if (command.equals("/start")) {
            start(chat, update, words.length > 1 ? words[1] : null);
            return;
        }
        boolean ru = russian(chat, update);
        if (command.equals("/lang")) {
            if (!"ru".equals(arg) && !"en".equals(arg)) {
                reply(chat, ru ? "Так: /lang ru или /lang en." : "Use /lang en or /lang ru.");
                return;
            }
            accounts.setLang(chat, arg);
            reply(chat, "ru".equals(arg) ? "Теперь по-русски: ответы, сигналы и итоги." : "English from now on: replies, signals and summaries.");
            return;
        }
        if (command.equals("/signals")) {
            replyWithButtons(chat, commands.handle(accounts.telegramUser(chat).getId(), "/signals", ru), presetButtons(ru));
            return;
        }
        if (command.equals("/mute") && arg == null) {
            replyWithButtons(chat, ru ? "На сколько поставить сигналы на паузу?" : "Pause signals for how long?", muteButtons(ru));
            return;
        }
        if (command.equals("/weekly")) {
            if (!"on".equals(arg) && !"off".equals(arg)) {
                reply(chat, ru ? "Так: /weekly on или /weekly off." : "Use /weekly on or /weekly off.");
                return;
            }
            accounts.setWeekly(chat, "on".equals(arg));
            reply(chat, "on".equals(arg) ? (ru ? "Итог недели будет приходить по понедельникам." : "The week's summary comes on Mondays.")
                    : (ru ? "Итог недели больше не придёт. /weekly on вернёт." : "No more weekly summaries. /weekly on brings them back."));
            return;
        }
        if (command.equals("/invite")) {
            reply(chat, invite(ru));
            return;
        }
        if (command.equals("/premium")) {
            premium(chat, ru);
            return;
        }
        if (command.equals("/paysupport")) {
            paySupport(chat, update, ru);
            return;
        }
        if (command.equals("/digest")) {
            reply(chat, digest(ru || words.length > 1 && words[1].equalsIgnoreCase("ru")));
            return;
        }
        if (owner && command.equals("/visits")) {
            reply(chat, visitReport(words.length > 1 ? words[1] : null));
            return;
        }
        if (command.equals("/stop")) {
            accounts.unsubscribe(chat);
            reply(chat, ru ? "Остановлено. Настройки сохранены, /start включит сигналы снова."
                    : "Stopped. Your settings are kept; /start turns signals back on.");
            return;
        }
        long userId = accounts.telegramUser(chat).getId();
        if (!BotCommands.slow(update.text())) {
            reply(chat, commands.handle(userId, update.text(), ru));
            return;
        }
        // the model may take half a minute, and a payment waiting in the same queue has ten seconds
        Thread.ofVirtual().name("bot-question").start(() -> {
            try {
                reply(chat, commands.handle(userId, update.text(), ru));
            } catch (RuntimeException e) {
                log.warn("Telegram: a question failed: {}", api.redact(String.valueOf(e.getMessage())));
            }
        });
    }

    /**
     * /start: subscribes, counts where the person came from, and greets. A brand new chat starts on
     * the calm preset and gets the language of its Telegram app until it says otherwise with /lang.
     */
    private void start(long chat, TelegramUpdate update, String source) {
        boolean brandNew = !accounts.known(chat);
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
            premium(chat, ru);
            return;
        }
        if (forAlert) {
            long userId = accounts.telegramUser(chat).getId();
            reply(chat, commands.handle(userId, "/alert " + alert.group(1) + " " + alert.group(2).replace('_', '.'), ru));
            if (brandNew) {
                // asked for one alert, not for the whole market's signals
                accounts.setWatchlistOnly(userId, true);
                reply(chat, BotCommands.welcomeToAlert(ru));
            }
            return;
        }
        String coin = coinLink(source);
        if (coin != null) {
            long userId = accounts.telegramUser(chat).getId();
            reply(chat, commands.handle(userId, "/watch " + coin, ru));
            if (!brandNew) {
                return;
            }
            // whoever pressed "follow BTC" wants BTC, all of it, and not the rest of the market
            if (!accounts.watchlistOf(userId).isEmpty()) {
                accounts.setWatchlistOnly(userId, true);
                reply(chat, BotCommands.welcomeToCoin(ru));
                return;
            }
            Presets.CALM.apply(accounts, userId);
        }
        replyWithButtons(chat, (fresh ? "" : ru ? "С возвращением.\n\n" : "Welcome back.\n\n") + BotCommands.welcome(ru), presetButtons(ru));
    }

    /** The coin a /start link names, or null when it names none. */
    static String coinLink(String source) {
        return source != null && source.startsWith(COIN_LINK) && source.length() > COIN_LINK.length()
                ? source.substring(COIN_LINK.length()) : null;
    }

    /** The person's language: the one they chose or were given at /start, else their Telegram app's. */
    private boolean russian(long chat, TelegramUpdate update) {
        String lang = accounts.telegramUser(chat).getLang();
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
        long userId = accounts.telegramUser(chat).getId();
        String data = press.data();
        String note = null;
        try {
            if (data.startsWith("preset:")) {
                Presets preset = Presets.fromKey(data.substring(7)).orElseThrow();
                preset.apply(accounts, userId);
                note = (ru ? "Пресет: " + preset.ru : "Preset: " + preset.en);
                api.editMessage(chat, press.messageId(), commands.handle(userId, "/signals", ru), presetButtons(ru));
            } else if (data.startsWith("mute:")) {
                String answer = commands.mute(userId, data.substring(5), ru);
                note = answer;
                api.editMessage(chat, press.messageId(), answer, muteButtons(ru));
            }
        } catch (RuntimeException e) {
            log.warn("Telegram: button {} failed: {}", data, api.redact(e.getMessage()));
        }
        try {
            api.answerCallback(press.id(), note);
        } catch (RuntimeException e) {
            log.warn("Telegram: callback answer failed: {}", api.redact(e.getMessage()));
        }
    }

    /** A link to the bot that counts who came by invitation: only the count, no rewards and no names. */
    private String invite(boolean ru) {
        if (username.isEmpty()) {
            return ru ? "Ссылка появится, когда бот узнает своё имя. Попробуй через минуту." : "The link needs the bot's name; try again in a minute.";
        }
        String link = "https://t.me/" + username + "?start=invite";
        return ru ? "Позови друга этой ссылкой:\n" + link + "\n\nПо ней видно только, сколько людей пришло по приглашению, — никаких наград и имён."
                : "Bring a friend with this link:\n" + link + "\n\nIt only counts how many came by invitation: no rewards, no names.";
    }

    private void weeklyLoop() {
        while (running) {
            ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
            try {
                if (WeeklySummary.due(weeklyHour, now)) {
                    sendWeekly(now.toInstant());
                }
            } catch (RuntimeException e) {
                // whoever has not had their week yet is still due a minute later
                log.warn("Telegram: weekly summaries interrupted: {}", api.redact(e.toString()));
            }
            sleep(60_000);
        }
    }

    /** Sends the week to everyone due: once per person per week, even across a restart in that hour. */
    int sendWeekly(Instant now) {
        long ms = now.toEpochMilli();
        List<Signal> week = history.since(now.minusMillis(WeeklySummary.WEEK_MS));
        int sent = 0;
        for (var user : accounts.weeklyDue(now)) {
            if (!config.open() && !isOwner(user.getTelegramChatId())) {
                continue;
            }
            List<String> watchlist = accounts.watchlistOf(user.getId());
            boolean ru = "ru".equals(user.getLang());
            sender.deliver(user.getTelegramChatId(), WeeklySummary.format(WeeklySummary.moves(week, watchlist, ms), !watchlist.isEmpty(), ru));
            accounts.weeklySent(user.getId(), now);
            sent++;
            sleep(TelegramSender.GAP_MS);
        }
        return sent;
    }

    private static String day(Instant at, boolean ru) {
        return (ru ? DAY_RU : DAY).format(at);
    }

    /** What premium gives and, when it is on sale, an invoice in Stars. Switched off, it only says so. */
    private void premium(long chat, boolean ru) {
        PremiumProperties p = premium.properties();
        if (!premium.enabled()) {
            reply(chat, ru ? "Премиум не продаётся. Pulse бесплатный, и то, что есть сейчас, бесплатным останется."
                    : "Premium is not on sale. Pulse is free, and what you get now stays free.");
            return;
        }
        StringBuilder text = new StringBuilder("<b>").append(TelegramFormat.escape(p.title())).append("</b>\n");
        premium.perks(ru, explain.aiEnabled()).forEach(perk -> text.append("• ").append(TelegramFormat.escape(perk)).append('\n'));
        text.append('\n').append(p.priceStars()).append(ru ? " Stars, дней: " : " Stars for ").append(p.days()).append(ru ? "." : " days.");
        premium.activeUntil(chat, Instant.now()).ifPresent(until -> text.append(ru ? " Твой премиум до " : " Yours runs until ")
                .append(day(until, ru)).append(ru ? " UTC, новая оплата добавит срок." : " UTC; paying now adds to it."));
        text.append(ru ? "\n<i>Вопросы по оплате: /paysupport.</i>" : "\n<i>Questions about a payment: /paysupport.</i>");
        reply(chat, text.toString());
        try {
            api.sendInvoice(chat, p.title(), p.description(), PremiumProperties.PAYLOAD, p.title() + ", " + p.days() + " days", p.priceStars());
        } catch (RuntimeException e) {
            log.warn("Telegram: invoice failed: {}", api.redact(e.getMessage()));
        }
    }

    private void answerPreCheckout(TelegramUpdate.PreCheckout query, boolean allowed) {
        boolean ok = allowed && premium.acceptable(query.payload(), query.currency(), query.amount());
        try {
            api.answerPreCheckoutQuery(query.id(), ok, ok ? null : "This invoice is no longer valid. Send /premium for a new one.");
        } catch (RuntimeException e) {
            log.warn("Telegram: pre-checkout answer failed: {}", api.redact(e.getMessage()));
        }
    }

    /** The Stars are taken: record the period, thank the buyer, tell the owner. */
    private void onPayment(long chat, TelegramUpdate.Payment payment) {
        if (!PremiumProperties.PAYLOAD.equals(payment.payload()) || !"XTR".equals(payment.currency())) {
            log.warn("Telegram: payment from chat {} for an unknown invoice ({} {})", chat, payment.amount(), payment.currency());
            return;
        }
        Instant until;
        try {
            until = premium.recordPayment(chat, payment.chargeId(), payment.amount(), Instant.now());
        } catch (RuntimeException e) {
            log.error("Telegram: payment {} from chat {} is not recorded yet, it will be tried again: {}", payment.chargeId(), chat, e.toString());
            if (unrecorded.add(payment.chargeId())) {
                tellOwner("telegram-premium", "Premium: chat " + chat + " paid " + payment.amount() + " Stars, but the payment could not be recorded. "
                        + "I keep trying and write again when it is. Charge <code>" + TelegramFormat.escape(payment.chargeId()) + "</code>");
            }
            throw e;
        }
        unrecorded.remove(payment.chargeId());
        boolean ru = "ru".equals(accounts.telegramUser(chat).getLang());
        sender.deliver(chat, ru ? "Спасибо! Премиум включён до " + day(until, true) + " UTC." : "Thank you! Premium is on until " + day(until, false) + " UTC.");
        tellOwner("telegram-premium", "Premium: chat " + chat + " paid " + payment.amount() + " Stars, until " + DAY.format(until)
                + " UTC. Charge <code>" + TelegramFormat.escape(payment.chargeId()) + "</code>");
    }

    /** Telegram asks every bot that sells to answer /paysupport; the owner gets the message. */
    private void paySupport(long chat, TelegramUpdate update, boolean ru) {
        reply(chat, ru ? "Напиши, что не так с оплатой, в том же сообщении, что и /paysupport, например "
                + "<code>/paysupport списалось дважды</code>. Владелец прочитает и ответит здесь, возврат приходит в Stars."
                : "Write what went wrong with the payment in the same message as /paysupport, e.g. "
                + "<code>/paysupport paid twice</code>. The owner reads it and answers here; refunds go back in Stars.");
        String text = update.text().trim();
        if (text.contains(" ")) {
            tellOwner("telegram-support", "Payment support from chat " + chat + (update.username() == null ? "" : " (@" + update.username() + ")")
                    + ":\n" + TelegramFormat.escape(text.substring(text.indexOf(' ') + 1)));
        }
    }

    /** The site funnel, for the owner only: everyone else gets "unknown command" like for any typo. */
    private String visitReport(String arg) {
        int days = VisitReport.days(arg);
        return VisitReport.format(visits.since(VisitReport.from(LocalDate.now(ZoneOffset.UTC), days)), days);
    }

    /** Keeps one chat from hogging the bot: a script sending commands nonstop gets ignored. */
    boolean allowCommand(long chat, long now) {
        synchronized (commandCounts) {
            if (commandCounts.size() > 10_000) {
                commandCounts.values().removeIf(c -> now - c[0] >= 60_000);
            }
            long[] window = commandCounts.computeIfAbsent(chat, k -> new long[] {now, 0});
            if (now - window[0] >= 60_000) {
                window[0] = now;
                window[1] = 0;
            }
            return ++window[1] <= COMMANDS_PER_MINUTE;
        }
    }

    private void postToChannel() {
        long delayMinutes = channel.delayMs() / 60_000;
        long tick = Math.min(CHANNEL_TICK_MS, Math.max(200, channel.delayMs() / 4));
        while (running) {
            sleep(tick);
            List<Signal> due = channel.takeDue(System.currentTimeMillis());
            if (due.isEmpty()) {
                continue;
            }
            Map<String, Double> prices = new HashMap<>();
            due.forEach(s -> {
                Double price = market.price(s.symbol());
                if (price != null) {
                    prices.put(s.symbol(), price);
                }
            });
            try {
                api.sendMessage((Object) config.channel(), TelegramFormat.channel(due, prices, delayMinutes, username, config.siteUrl()));
            } catch (RuntimeException e) {
                // most often the bot is not an admin of the channel
                log.warn("Telegram: channel post failed: {}", api.redact(e.getMessage()));
            }
        }
    }

    /** The digest as of now: the last 24 hours of signals and liquidations, the walls standing now. */
    String digest(boolean ru) {
        long now = System.currentTimeMillis();
        List<Signal> moves = DailyDigest.sharpest(history.since(Instant.ofEpochMilli(now - DailyDigest.DAY_MS)), now, DailyDigest.MOVES);
        return DailyDigest.format(moves, market.liquidatedSince(now - DailyDigest.DAY_MS),
                DailyDigest.largest(density.latest().walls(), DailyDigest.WALLS), now, ru);
    }

    /** Once a day, in the configured hour. */
    static boolean digestDue(Integer hour, ZonedDateTime now, LocalDate lastPosted) {
        return hour != null && now.getHour() == hour && !now.toLocalDate().equals(lastPosted);
    }

    /**
     * Posts the digest to the channel if it is due at {@code now}; true if it went out. The day is
     * claimed in the database first, so a restart inside the hour does not post it twice, and given
     * back if Telegram did not take it, so it is tried again ten minutes later.
     */
    boolean postDigestIfDue(ZonedDateTime now) {
        ZonedDateTime retryAt = digestRetryAt;
        if (!running || channel == null || !digestDue(config.digestHour(), now, digestPostedFor) || retryAt != null && now.isBefore(retryAt)) {
            return false;
        }
        boolean ours = digests.claim(now.toLocalDate());
        digestPostedFor = now.toLocalDate();
        if (!ours) {
            return false; // posted before a restart
        }
        try {
            String site = TelegramFormat.siteLine(config.siteUrl(), config.digestInRussian());
            api.sendMessage((Object) config.channel(), digest(config.digestInRussian()) + (site.isEmpty() ? "" : "\n" + site));
            return true;
        } catch (RuntimeException e) {
            log.warn("Telegram: digest post failed: {}", api.redact(e.getMessage()));
            digestRetryAt = now.plusMinutes(10);
            digestPostedFor = null;
            digests.release(now.toLocalDate());
            return false;
        }
    }

    private void digestLoop() {
        while (running) {
            try {
                postDigestIfDue(ZonedDateTime.now(ZoneOffset.UTC));
            } catch (RuntimeException e) {
                log.warn("Telegram: digest not posted: {}", api.redact(e.toString()));
            }
            sleep(30_000);
        }
    }

    private void replyWithButtons(long chatId, String html, List<List<TelegramApi.Button>> keyboard) {
        try {
            api.sendMessage(chatId, html, keyboard);
        } catch (TelegramApi.Blocked e) {
            accounts.unsubscribe(chatId);
        } catch (RuntimeException e) {
            log.warn("Telegram: reply failed: {}", api.redact(e.getMessage()));
        }
    }

    private void reply(long chatId, String html) {
        try {
            api.sendMessage(chatId, html);
        } catch (TelegramApi.Blocked e) {
            accounts.unsubscribe(chatId);
        } catch (RuntimeException e) {
            log.warn("Telegram: reply failed: {}", api.redact(e.getMessage()));
        }
    }

    @PreDestroy
    void stop() {
        running = false;
        if (sender != null) {
            sender.stop();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
