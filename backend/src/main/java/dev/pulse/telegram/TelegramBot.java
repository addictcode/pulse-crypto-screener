package dev.pulse.telegram;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import dev.pulse.account.AccountService;
import dev.pulse.account.DeliverySettings;
import dev.pulse.alert.AlertFired;
import dev.pulse.alert.AlertService;
import dev.pulse.ask.AskService;
import dev.pulse.config.OwnerNotice;
import dev.pulse.config.PulseProperties;
import dev.pulse.depth.DensityScanner;
import dev.pulse.depth.OrderBookStore;
import dev.pulse.explain.ExplainService;
import dev.pulse.market.MarketStore;
import dev.pulse.premium.PremiumService;
import dev.pulse.setup.SetupClosed;
import dev.pulse.setup.SetupOpened;
import dev.pulse.signal.SignalFired;
import dev.pulse.signal.SignalHistory;
import dev.pulse.visit.VisitLog;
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
 * <p>
 * This class starts and stops the parts, polls for updates and hands events on. The rest is in
 * {@link BotUpdates} (incoming messages), {@link BotCommands}, {@link BotPayments},
 * {@link BotChannel} and {@link WeeklyDelivery}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "pulse.telegram", name = "enabled", havingValue = "true")
class TelegramBot {

    private final PulseProperties.Telegram config;
    private final AccountService accounts;
    private final MarketStore market;
    private final BotCommands commands;
    private final VisitLog visits;
    private final TelegramLinks links;
    private final SignalHistory history;
    private final DensityScanner density;
    private final DigestLog digests;
    private final PremiumService premium;
    private final ExplainService explain;
    private final AlertService alerts;
    private final PaymentInbox inbox;
    /** After a few messages in an hour a chat gets the next signals together, this often. */
    private final Duration paceGap;
    /** Mondays at this hour (UTC) every subscriber gets their week; negative: never. */
    private final int weeklyHour;

    private TelegramApi api;
    private TelegramSender sender;
    private BotReplies replies;
    private BotPayments payments;
    private BotUpdates updates;
    private WeeklyDelivery weekly;
    /** Null without a channel. */
    private BotChannel channel;
    private volatile String username = "";
    private volatile boolean running;

    TelegramBot(PulseProperties properties, AccountService accounts, SignalHistory history, MarketStore market,
                OrderBookStore books, DensityScanner density, AlertService alerts, VisitLog visits, TelegramLinks links,
                PremiumService premium, ExplainService explain, AskService ask, DigestLog digests, PaymentInbox inbox, @Value("${pulse.telegram.weekly-hour:9}") int weeklyHour,
                @Value("${pulse.telegram.pace-gap:15m}") Duration paceGap) {
        this.alerts = alerts;
        this.inbox = inbox;
        this.paceGap = paceGap;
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
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (config.token() == null || config.token().isBlank()) {
            log.error("Telegram: enabled but PULSE_TELEGRAM_TOKEN is empty, bot not started");
            return;
        }
        api = new TelegramApi(config.apiUrl(), config.token());
        sender = new TelegramSender(api, accounts::unsubscribe, chat -> accounts.receiving(chat, Instant.now()), new Pace(paceGap.toMillis()));
        replies = new BotReplies(api, sender, accounts, config.ownerChatId());
        BotDigest digest = new BotDigest(history, market, density);
        payments = new BotPayments(premium, explain, accounts, inbox, replies, api);
        updates = new BotUpdates(config, accounts, visits, commands, payments, new BotForget(accounts, alerts, premium), digest, replies,
                api, () -> username);
        weekly = new WeeklyDelivery(weeklyHour, config.open(), accounts, history, replies);
        if (config.hasChannel()) {
            channel = new BotChannel(config, market, digest, digests, api, () -> username);
        }
        running = true;
        if (config.ownerChatId() != null) {
            accounts.telegramUser(config.ownerChatId());
        } else if (!config.open()) {
            log.warn("Telegram: no owner chat id yet; message the bot and it will tell you yours");
        }
        try {
            api.setMyCommands(BotTexts.menu(premium.enabled(), false), null);
            api.setMyCommands(BotTexts.menu(premium.enabled(), true), "ru");
            username = api.username();
            links.reported(username);
        } catch (RuntimeException e) {
            log.warn("Telegram: could not set up the bot profile: {}", api.redact(e.getMessage()));
        }
        sender.start();
        Thread.ofVirtual().name("telegram-poll").start(this::poll);
        if (weeklyHour >= 0) {
            weekly.start();
        }
        if (channel != null) {
            channel.start();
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
            if ((config.open() || replies.isOwner(recipient.telegramChatId())) && recipient.wants(event.signal(), now)) {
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
        if (chat != null && (config.open() || replies.isOwner(chat))) {
            Thread.ofVirtual().name("telegram-alert").start(() -> replies.deliver(chat, TelegramFormat.alert(event, settings.russian(false))));
        }
    }

    @EventListener
    void onSetupOpened(SetupOpened event) {
        if (running) {
            replies.tellOwner("telegram-setup", TelegramFormat.setupOpened(event.trade()));
        }
    }

    @EventListener
    void onSetupClosed(SetupClosed event) {
        if (running) {
            replies.tellOwner("telegram-setup", TelegramFormat.setupClosed(event.trade()));
        }
    }

    @EventListener
    void onOwnerNotice(OwnerNotice notice) {
        if (running) {
            replies.tellOwner("telegram-notice", TelegramFormat.escape(notice.text()));
        }
    }

    private void poll() {
        long offset = 0;
        int failures = 0;
        while (running) {
            payments.retryKept(System.currentTimeMillis());
            try {
                List<TelegramUpdate> received = api.getUpdates(offset);
                failures = 0;
                for (TelegramUpdate update : received) {
                    if (update.payment() == null && update.refund() == null) {
                        offset = update.updateId() + 1;
                    }
                    updates.handle(update, System.currentTimeMillis());
                    // Stars have moved: until that is in our database, in the inbox at least, Telegram has to keep it
                    offset = update.updateId() + 1;
                }
            } catch (RuntimeException e) {
                long backoff = Math.min(60_000, 1_000L << Math.min(failures++, 6));
                log.warn("Telegram: polling failed ({}), retrying in {} s", api.redact(e.getMessage()), backoff / 1000);
                sleep(backoff);
            }
        }
    }

    /** @see BotChannel#postDigestIfDue */
    boolean postDigestIfDue(ZonedDateTime now) {
        return running && channel != null && channel.postDigestIfDue(now);
    }

    /** @see BotChannel#digestDue */
    static boolean digestDue(Integer hour, ZonedDateTime now, LocalDate lastPosted) {
        return BotChannel.digestDue(hour, now, lastPosted);
    }

    /** @see WeeklyDelivery#send */
    int sendWeekly(Instant now) {
        return weekly.send(now);
    }

    @PreDestroy
    void stop() {
        running = false;
        if (sender != null) {
            sender.stop();
            weekly.stop();
        }
        if (channel != null) {
            channel.stop();
        }
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
