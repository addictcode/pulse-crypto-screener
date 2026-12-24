package dev.pulse.telegram;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A Bot API that remembers offsets like the real one: an update is delivered again on every
 * getUpdates until the bot asks for a later offset, and is gone for good after that.
 */
final class FakeTelegram implements AutoCloseable {

    private static final Pattern OFFSET = Pattern.compile("(?:^|&)offset=(\\d+)");

    /** "method body" of every call that was answered with success. */
    final List<String> calls = new CopyOnWriteArrayList<>();
    /** The same for the calls answered with an error. */
    final List<String> refused = new CopyOnWriteArrayList<>();
    private final Map<Long, String> updates = new ConcurrentSkipListMap<>();
    private final Map<Long, AtomicInteger> failures = new ConcurrentHashMap<>();
    private final Map<Long, String> errors = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final HttpServer server;

    FakeTelegram() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::answer);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Refuses the next {@code times} messages to the chat with this JSON error, whose error_code is the HTTP status. */
    void refuse(long chat, int times, String error) {
        errors.put(chat, error);
        failures.put(chat, new AtomicInteger(times));
    }

    void message(long chat, String text) {
        update("\"message\":{\"chat\":{\"id\":" + chat + "},\"from\":{\"id\":" + chat + "},\"text\":\"" + text + "\"}");
    }

    void payment(long chat, String chargeId) {
        update("\"message\":{\"chat\":{\"id\":" + chat + "},\"from\":{\"id\":" + chat + "},\"successful_payment\":{\"currency\":\"XTR\","
                + "\"total_amount\":250,\"invoice_payload\":\"pulse-premium\",\"telegram_payment_charge_id\":\"" + chargeId + "\"}}");
    }

    void refund(long chat, String chargeId) {
        update("\"message\":{\"chat\":{\"id\":" + chat + "},\"from\":{\"id\":" + chat + "},\"refunded_payment\":{\"currency\":\"XTR\","
                + "\"total_amount\":250,\"invoice_payload\":\"pulse-premium\",\"telegram_payment_charge_id\":\"" + chargeId + "\"}}");
    }

    void press(long chat, String data) {
        update("\"callback_query\":{\"id\":\"cb\",\"from\":{\"id\":" + chat + "},\"message\":{\"message_id\":7,\"chat\":{\"id\":" + chat
                + "}},\"data\":\"" + data + "\"}");
    }

    /** Whether the bot has asked for later updates, after which Telegram no longer keeps these. */
    boolean delivered() {
        return updates.isEmpty();
    }

    private void update(String content) {
        long id = ids.incrementAndGet();
        updates.put(id, "{\"update_id\":" + id + "," + content + "}");
    }

    boolean awaitCall(Predicate<String> match) {
        return await(() -> calls.stream().anyMatch(match));
    }

    static boolean await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            sleep(50);
        }
        return false;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void answer(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestURI().getPath().replaceFirst("^.*/", "");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (method.equals("getUpdates")) {
            Matcher offset = OFFSET.matcher(exchange.getRequestURI().getQuery());
            long from = offset.find() ? Long.parseLong(offset.group(1)) : 0;
            updates.keySet().removeIf(id -> id < from);
            if (updates.isEmpty()) {
                sleep(100);
            }
            respond(exchange, 200, "{\"ok\":true,\"result\":[" + String.join(",", updates.values()) + "]}");
            return;
        }
        if (method.equals("getMe")) {
            respond(exchange, 200, "{\"ok\":true,\"result\":{\"username\":\"PulseTestBot\"}}");
            return;
        }
        for (Map.Entry<Long, AtomicInteger> f : failures.entrySet()) {
            if ((body.contains("\"chat_id\":" + f.getKey()) || body.contains("\"user_id\":" + f.getKey())) && f.getValue().getAndDecrement() > 0) {
                String error = errors.get(f.getKey());
                refused.add(method + " " + body);
                respond(exchange, Integer.parseInt(error.replaceFirst("(?s)^.*\"error_code\":(\\d+).*$", "$1")), error);
                return;
            }
        }
        calls.add(method + " " + body);
        respond(exchange, 200, "{\"ok\":true,\"result\":true}");
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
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
