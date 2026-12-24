package dev.pulse.telegram;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;

import dev.pulse.signal.Signal;
import lombok.extern.slf4j.Slf4j;

/**
 * Delivers signals at a pace Telegram accepts: about one message per second per chat and 30 a
 * second across all chats. When signals pile up faster than that, a chat's backlog goes out as
 * one digest instead of a burst, and {@link Pace} keeps a stormy day from being hundreds of messages.
 */
@Slf4j
final class TelegramSender {

    static final long PAUSE_MS = 1_100;
    /** 25 messages a second overall, under Telegram's 30. */
    static final long GAP_MS = 40;
    /** Nothing to send: how long to wait for a signal before looking around again. */
    static final long IDLE_MS = 60_000;
    static final int DIGEST_FROM = 3;
    static final int DIGEST_MAX = 15;
    /** One signal can go to every subscriber at once; take a whole round of them per pass. */
    static final int DRAIN_MAX = 10_000;

    private record Outgoing(long chatId, Signal signal, boolean ru) {
    }

    private final TelegramApi api;
    private final LongConsumer onBlocked;
    private final LongPredicate wanted;
    private final Pace pace;
    private final BlockingQueue<Outgoing> queue = new LinkedBlockingQueue<>();
    private volatile boolean running;

    /**
     * @param onBlocked told the chat id of anyone who blocked the bot, to stop sending them signals
     * @param wanted    whether a chat still gets signals, asked before sending those that had to wait
     * @param pace      how many messages a chat gets before signals are put together
     */
    TelegramSender(TelegramApi api, LongConsumer onBlocked, LongPredicate wanted, Pace pace) {
        this.wanted = wanted;
        this.pace = pace;
        this.api = api;
        this.onBlocked = onBlocked;
    }

    void start() {
        running = true;
        Thread.ofVirtual().name("telegram-sender").start(this::loop);
    }

    void stop() {
        running = false;
    }

    void enqueue(long chatId, Signal signal) {
        enqueue(chatId, signal, false);
    }

    void enqueue(long chatId, Signal signal, boolean ru) {
        queue.add(new Outgoing(chatId, signal, ru));
    }

    private void loop() {
        while (running) {
            try {
                Outgoing first = queue.poll(pace.untilNext(System.currentTimeMillis(), IDLE_MS), TimeUnit.MILLISECONDS);
                List<Outgoing> batch = new ArrayList<>();
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch, DRAIN_MAX - 1);
                }
                batch.forEach(o -> pace.add(o.chatId(), o.signal(), o.ru()));
                List<Pace.Ready> ready = pace.ready(System.currentTimeMillis());
                for (Pace.Ready chat : ready) {
                    if (!chat.waited() || stillWanted(chat.chatId())) {
                        deliver(chat.chatId(), text(chat));
                    }
                    Thread.sleep(GAP_MS);
                }
                if (!ready.isEmpty()) {
                    Thread.sleep(PAUSE_MS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Between the signal and its turn the person may have said /stop, /mute or /forget. */
    private boolean stillWanted(long chatId) {
        try {
            return wanted.test(chatId);
        } catch (RuntimeException e) {
            log.warn("Telegram: could not check chat {}, sending: {}", chatId, api.redact(e.getMessage()));
            return true;
        }
    }

    private static String text(Pace.Ready chat) {
        List<Signal> signals = chat.signals();
        if (signals.size() < DIGEST_FROM && !(chat.waited() && signals.size() > 1)) {
            return String.join("\n\n", signals.stream().map(s -> TelegramFormat.signal(s, chat.ru())).toList());
        }
        List<Signal> shown = signals.subList(Math.max(0, signals.size() - DIGEST_MAX), signals.size());
        return TelegramFormat.digest(shown, signals.size(), chat.waited(), chat.ru());
    }

    /**
     * Sends one message now, on the caller's thread, trying again when Telegram asks to wait or
     * cannot be reached. Never throws: the loop above has everybody else's signals to send.
     */
    void deliver(long chatId, String text) {
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                api.sendMessage(chatId, text);
                return;
            } catch (TelegramApi.RateLimited e) {
                log.warn("Telegram: {}, waiting", e.getMessage());
                sleep(e.retryAfterSeconds * 1000);
            } catch (TelegramApi.Blocked e) {
                log.info("Telegram: chat {} blocked the bot, unsubscribing", chatId);
                unsubscribe(chatId);
                return;
            } catch (RuntimeException e) {
                log.warn("Telegram: send failed: {}", api.redact(e.getMessage()));
                sleep(2_000);
            }
        }
    }

    private void unsubscribe(long chatId) {
        try {
            onBlocked.accept(chatId);
        } catch (RuntimeException e) {
            // no database for a moment: the next message to this chat is refused too and tries again
            log.warn("Telegram: chat {} could not be unsubscribed: {}", chatId, api.redact(e.getMessage()));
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
