package dev.pulse.stream;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import lombok.extern.slf4j.Slf4j;

/**
 * One connected browser: its own queue and its own virtual thread that writes it to the socket.
 * Writing blocks for as long as the other side does not read, so whoever broadcasts only puts the
 * message in the queue, and a phone on a bad connection holds up nobody but itself. A client that
 * falls too far behind, or cannot be written to, is closed: the browser then connects again and
 * gets a fresh snapshot, instead of showing frozen prices as live ones.
 */
@Slf4j
final class StreamClient {

    static final long SEND_TIME_LIMIT_MS = 5_000;
    static final int BUFFER_LIMIT_BYTES = 4 * 1024 * 1024;

    private final WebSocketSession session;
    private final StreamStats stats;
    private final Runnable onClosed;
    private record Waiting(TextMessage message, long since) {
    }

    private final BlockingQueue<Waiting> queue = new LinkedBlockingQueue<>();
    private final AtomicInteger queuedBytes = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean();
    /** When the message being written now was started; 0 while nothing is. */
    private volatile long sendingSince;
    private final Thread writer;
    private final Focus focus = new Focus();
    private long talkingSince;
    private int said;

    /** @param onClosed told once, when this client gets no more messages */
    StreamClient(WebSocketSession session, StreamStats stats, Runnable onClosed) {
        this.session = session;
        this.stats = stats;
        this.onClosed = onClosed;
        this.writer = Thread.ofVirtual().name("stream-" + session.getId()).unstarted(this::write);
    }

    void start() {
        writer.start();
    }

    Focus focus() {
        return focus;
    }

    /** Whether this browser may still say something in the current minute. */
    synchronized boolean mayTalk(long now, int perMinute) {
        if (now - talkingSince >= 60_000) {
            talkingSince = now;
            said = 0;
        }
        return ++said <= perMinute;
    }

    /** Never blocks. */
    void send(TextMessage message) {
        if (closed.get()) {
            return;
        }
        long since = sendingSince;
        if (since != 0 && System.currentTimeMillis() - since > SEND_TIME_LIMIT_MS) {
            close("a message has been on its way for over " + SEND_TIME_LIMIT_MS + " ms");
            return;
        }
        if (queuedBytes.addAndGet(message.getPayloadLength()) > BUFFER_LIMIT_BYTES) {
            close("too much is waiting to be sent");
            return;
        }
        queue.add(new Waiting(message, System.currentTimeMillis()));
    }

    /** The connection is over: nothing more to write. */
    void stop() {
        if (closed.compareAndSet(false, true)) {
            onClosed.run();
        }
        writer.interrupt();
    }

    private void write() {
        try {
            while (!closed.get()) {
                Waiting next = queue.take();
                TextMessage message = next.message();
                sendingSince = System.currentTimeMillis();
                session.sendMessage(message);
                sendingSince = 0;
                queuedBytes.addAndGet(-message.getPayloadLength());
                long now = System.currentTimeMillis();
                stats.sent(now, now - next.since(), message.getPayloadLength());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            close(String.valueOf(e.getMessage()));
        }
    }

    private void close(String why) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        log.debug("closing client {}: {}", session.getId(), why);
        stats.tooSlow();
        onClosed.run();
        queue.clear();
        // closing waits for the write in progress, so it must not happen on the broadcaster's thread
        Thread.ofVirtual().name("stream-close-" + session.getId()).start(() -> {
            try {
                session.close(CloseStatus.SESSION_NOT_RELIABLE);
            } catch (IOException | RuntimeException e) {
                log.debug("client {} did not close cleanly: {}", session.getId(), e.getMessage());
            }
            writer.interrupt();
        });
    }
}
