package dev.pulse.telegram;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import dev.pulse.config.PulseProperties;
import dev.pulse.market.MarketStore;
import dev.pulse.signal.Signal;
import lombok.extern.slf4j.Slf4j;

/** The public channel: strong signals a few minutes late, and the digest once a day. */
@Slf4j
final class BotChannel {

    private static final long CHANNEL_TICK_MS = 15_000;

    private final PulseProperties.Telegram config;
    private final ChannelFeed feed;
    private final MarketStore market;
    private final BotDigest digest;
    private final DigestLog digests;
    private final TelegramApi api;
    private final Supplier<String> username;
    private volatile LocalDate digestPostedFor;
    /** After a digest that could not be posted: not again before this moment. */
    private volatile ZonedDateTime digestRetryAt;
    private volatile boolean running;

    /** @param username the bot's own name, empty until Telegram has told it */
    BotChannel(PulseProperties.Telegram config, MarketStore market, BotDigest digest, DigestLog digests, TelegramApi api, Supplier<String> username) {
        this.config = config;
        this.feed = new ChannelFeed(config.channelDelay(), config.channelPerHour(), config.channelStrength());
        this.market = market;
        this.digest = digest;
        this.digests = digests;
        this.api = api;
        this.username = username;
    }

    void start() {
        running = true;
        Thread.ofVirtual().name("telegram-channel").start(this::postSignals);
        if (config.digestHour() != null) {
            Thread.ofVirtual().name("telegram-digest").start(this::digestLoop);
        }
    }

    void stop() {
        running = false;
    }

    void offer(Signal signal) {
        feed.offer(signal);
    }

    private void postSignals() {
        long delayMinutes = feed.delayMs() / 60_000;
        long tick = Math.min(CHANNEL_TICK_MS, Math.max(200, feed.delayMs() / 4));
        while (running) {
            TelegramBot.sleep(tick);
            List<Signal> due = feed.takeDue(System.currentTimeMillis());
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
                api.sendMessage((Object) config.channel(), TelegramFormat.channel(due, prices, delayMinutes, username.get(), config.siteUrl()));
            } catch (RuntimeException e) {
                // most often the bot is not an admin of the channel
                log.warn("Telegram: channel post failed: {}", api.redact(e.getMessage()));
            }
        }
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
        if (!running || !digestDue(config.digestHour(), now, digestPostedFor) || retryAt != null && now.isBefore(retryAt)) {
            return false;
        }
        boolean ours = digests.claim(now.toLocalDate());
        digestPostedFor = now.toLocalDate();
        if (!ours) {
            return false; // posted before a restart
        }
        try {
            String site = TelegramFormat.siteLine(config.siteUrl(), config.digestInRussian());
            api.sendMessage((Object) config.channel(), digest.text(config.digestInRussian()) + (site.isEmpty() ? "" : "\n" + site));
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
            TelegramBot.sleep(30_000);
        }
    }
}
