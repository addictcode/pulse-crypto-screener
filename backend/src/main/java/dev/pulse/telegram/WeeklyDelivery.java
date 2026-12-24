package dev.pulse.telegram;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.function.Predicate;

import dev.pulse.account.AccountService;
import dev.pulse.account.UserAccount;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** The weekly summary: Mondays at the configured hour (UTC), to every subscriber who has not turned it off. */
@Slf4j
@RequiredArgsConstructor
final class WeeklyDelivery {

    private final int hour;
    private final boolean open;
    private final AccountService accounts;
    private final SignalHistory history;
    private final BotReplies replies;
    private volatile boolean running;

    void start() {
        running = true;
        Thread.ofVirtual().name("telegram-weekly").start(this::loop);
    }

    void stop() {
        running = false;
    }

    private void loop() {
        while (running) {
            sendIfDue(ZonedDateTime.now(ZoneOffset.UTC));
            TelegramBot.sleep(60_000);
        }
    }

    /** Never throws: the loop has to be alive next Monday too. */
    void sendIfDue(ZonedDateTime now) {
        try {
            if (WeeklySummary.due(hour, now)) {
                send(now.toInstant());
            } else if (WeeklySummary.dueLate(hour, now)) {
                // whoever slept through the hour gets their week in the morning
                Instant scheduled = now.withHour(hour).toInstant();
                send(now.toInstant(), user -> user.getQuiet() != null && user.getQuiet().covers(scheduled));
            }
        } catch (RuntimeException e) {
            // whoever has not had their week yet is still due a minute later
            log.warn("Telegram: weekly summaries interrupted: {}", e.toString());
        }
    }

    /** Sends the week to everyone due: once per person per week, even across a restart in that hour. */
    int send(Instant now) {
        return send(now, user -> true);
    }

    private int send(Instant now, Predicate<UserAccount> who) {
        List<UserAccount> due = accounts.weeklyDue(now).stream().filter(who).toList();
        if (due.isEmpty()) {
            return 0;
        }
        long ms = now.toEpochMilli();
        List<Signal> week = history.since(now.minusMillis(WeeklySummary.WEEK_MS));
        int sent = 0;
        for (UserAccount user : due) {
            if (!open && !replies.isOwner(user.getTelegramChatId())) {
                continue;
            }
            List<String> watchlist = accounts.watchlistOf(user.getId());
            boolean ru = "ru".equals(user.getLang());
            replies.deliver(user.getTelegramChatId(), WeeklySummary.format(WeeklySummary.moves(week, watchlist, ms), !watchlist.isEmpty(), ru));
            accounts.weeklySent(user.getId(), now);
            sent++;
            TelegramBot.sleep(TelegramSender.GAP_MS);
        }
        return sent;
    }
}
