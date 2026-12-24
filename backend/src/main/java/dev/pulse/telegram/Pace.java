package dev.pulse.telegram;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pulse.signal.Signal;

/**
 * How often one chat hears about signals. The first {@link #BURST} messages of an hour go at once;
 * after that there is a gap between messages, and what fires meanwhile goes as one. Nobody waits longer
 * than the gap, and a market that never calms down is four messages an hour instead of hundreds.
 * research/bot_load.py counts messages by the same rule. Used by the sender's thread only.
 */
final class Pace {

    static final int BURST = 4;
    static final long HOUR_MS = 3_600_000;

    /** @param waited some of the signals were held back, so the person may have changed their mind since */
    record Ready(long chatId, List<Signal> signals, boolean ru, boolean waited) {
    }

    private static final class Chat {
        final Deque<Long> sent = new ArrayDeque<>();
        final List<Signal> held = new ArrayList<>();
        boolean ru;
        boolean waited;
    }

    private final long gapMs;
    private final Map<Long, Chat> chats = new LinkedHashMap<>();

    /** @param gapMs zero: nothing waits */
    Pace(long gapMs) {
        this.gapMs = gapMs;
    }

    void add(long chatId, Signal signal, boolean ru) {
        Chat chat = chats.computeIfAbsent(chatId, k -> new Chat());
        chat.held.add(signal);
        chat.ru = ru;
    }

    /** Everything that may go now, one entry per chat; counted as sent. */
    List<Ready> ready(long now) {
        List<Ready> out = new ArrayList<>();
        chats.entrySet().removeIf(entry -> {
            Chat chat = entry.getValue();
            while (!chat.sent.isEmpty() && chat.sent.peekFirst() <= now - HOUR_MS) {
                chat.sent.removeFirst();
            }
            if (!chat.held.isEmpty()) {
                if (freeAt(chat) > now) {
                    chat.waited = true;
                    return false;
                }
                out.add(new Ready(entry.getKey(), List.copyOf(chat.held), chat.ru, chat.waited));
                chat.held.clear();
                chat.waited = false;
                if (gapMs > 0) {
                    chat.sent.addLast(now);
                }
            }
            return chat.sent.isEmpty();
        });
        return out;
    }

    private long freeAt(Chat chat) {
        return chat.sent.size() < BURST ? 0 : chat.sent.peekLast() + gapMs;
    }

    /** Milliseconds until the next held signals may go, or {@code otherwise} when none are held. */
    long untilNext(long now, long otherwise) {
        long wait = otherwise;
        for (Chat chat : chats.values()) {
            if (!chat.held.isEmpty()) {
                wait = Math.min(wait, Math.max(1, freeAt(chat) - now));
            }
        }
        return wait;
    }
}
