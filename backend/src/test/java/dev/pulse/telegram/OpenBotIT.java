package dev.pulse.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.pulse.TestcontainersConfiguration;
import dev.pulse.account.AccountService;
import dev.pulse.market.Instrument;
import dev.pulse.market.MarketStore;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalFired;
import dev.pulse.signal.SignalType;
import dev.pulse.visit.FunnelStep;
import dev.pulse.visit.VisitLog;
import dev.pulse.visit.VisitSource;

/**
 * The bot open to everyone, with a channel, against a fake Telegram Bot API.
 */
@SpringBootTest(properties = {
        "pulse.binance.enabled=false",
        "pulse.signals.enabled=false",
        "pulse.telegram.enabled=true",
        "pulse.telegram.token=TEST-TOKEN",
        "pulse.telegram.owner-chat-id=42",
        "pulse.telegram.open=true",
        "pulse.telegram.channel=@pulse_test",
        "pulse.telegram.channel-delay=1s"})
@Import(TestcontainersConfiguration.class)
class OpenBotIT {

    private static final long VISITOR = 77;
    private static final long BLOCKED = 66;
    private static final long STARTER = 55;
    private static final long RUSSIAN = 88;

    private static HttpServer telegram;
    private static final Queue<String> pendingUpdates = new ConcurrentLinkedQueue<>();
    private static final List<String> sent = new CopyOnWriteArrayList<>();
    private static final AtomicLong updateIds = new AtomicLong();
    private static final AtomicLong signalIds = new AtomicLong();

    @Autowired
    private MarketStore market;
    @Autowired
    private AccountService accounts;
    @Autowired
    private ApplicationEventPublisher events;
    @Autowired
    private VisitLog visits;
    @Autowired
    private TelegramLinks links;

    @BeforeAll
    static void startFakeTelegram() throws IOException {
        telegram = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        telegram.createContext("/botTEST-TOKEN/getUpdates", exchange -> {
            String update = pendingUpdates.poll();
            if (update == null) {
                sleep(100);
            }
            respond(exchange, 200, "{\"ok\":true,\"result\":[" + (update == null ? "" : update) + "]}");
        });
        telegram.createContext("/botTEST-TOKEN/sendMessage", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("\"chat_id\":" + BLOCKED)) {
                respond(exchange, 403, "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}");
                return;
            }
            sent.add(body);
            respond(exchange, 200, "{\"ok\":true,\"result\":{}}");
        });
        telegram.createContext("/botTEST-TOKEN/setMyCommands", exchange -> respond(exchange, 200, "{\"ok\":true,\"result\":true}"));
        telegram.createContext("/botTEST-TOKEN/getMe", exchange ->
                respond(exchange, 200, "{\"ok\":true,\"result\":{\"username\":\"PulseTestBot\"}}"));
        telegram.start();
    }

    @AfterAll
    static void stopFakeTelegram() {
        telegram.stop(0);
    }

    @DynamicPropertySource
    static void telegramUrl(DynamicPropertyRegistry registry) {
        registry.add("pulse.telegram.api-url", () -> "http://127.0.0.1:" + telegram.getAddress().getPort());
    }

    @BeforeEach
    void setUp() {
        market.onInstruments(List.of(new Instrument("WIFUSDT", "WIF", "USDT")));
        sent.clear();
    }

    @Test
    void anyoneCanStartAndStop() {
        message(VISITOR, "/start");
        assertThat(awaitSent(body -> body.contains("\"chat_id\":77") && body.contains("Signals start now"))).isTrue();

        fire("WIF jumps 2.8% for the visitor", 2.8);
        assertThat(awaitSent(body -> body.contains("\"chat_id\":77") && body.contains("for the visitor"))).isTrue();

        message(VISITOR, "/stop");
        assertThat(awaitSent(body -> body.contains("\"chat_id\":77") && body.contains("Stopped."))).isTrue();
        fire("WIF jumps after the stop", 2.8);
        assertThat(awaitSent(body -> body.contains("\"chat_id\":42") && body.contains("after the stop"))).as("the owner still gets it").isTrue();
        assertThat(sent.stream().filter(body -> body.contains("\"chat_id\":77") && body.contains("after the stop"))).isEmpty();
    }

    @Test
    void aStartFromTheSiteButtonIsTheLastStepOfTheFunnel() {
        message(STARTER, "/start site");
        // a new chat is greeted, not welcomed back
        assertThat(awaitSent(body -> body.contains("\"chat_id\":55") && body.contains("Signals start now"))).isTrue();
        assertThat(sent.stream().filter(body -> body.contains("\"chat_id\":55") && body.contains("Welcome back"))).isEmpty();

        assertThat(visits.since(LocalDate.now(ZoneOffset.UTC)))
                .anyMatch(r -> r.step() == FunnelStep.BOT_START && r.source() == VisitSource.SITE && r.count() >= 1);
    }

    @Test
    void followingACoinFromItsPageSendsThatCoinOnly() {
        long follower = 91;
        message(follower, "/start coin-WIF");
        assertThat(awaitSent(body -> body.contains("\"chat_id\":91") && body.contains("WIF added to your watchlist"))).isTrue();
        assertThat(awaitSent(body -> body.contains("\"chat_id\":91") && body.contains("something sharp happens to it"))).isTrue();

        long userId = accounts.telegramUser(follower).getId();
        assertThat(accounts.watchlistOf(userId)).containsExactly("WIFUSDT");
        assertThat(accounts.settings(userId).watchlistOnly()).isTrue();
        assertThat(visits.since(LocalDate.now(ZoneOffset.UTC)))
                .anyMatch(r -> r.step() == FunnelStep.BOT_START && r.source() == VisitSource.SITE && r.count() >= 1);
    }

    @Test
    void anAlertFromTheSiteIsSetAndNothingElseIsSent() {
        long visitor = 93;
        message(visitor, "/start alert-WIF-0_5");
        // without a live price the alert cannot tell its side, and the bot says so instead of guessing
        assertThat(awaitSent(body -> body.contains("\"chat_id\":93") && (body.contains("Alert set") || body.contains("No live price")))).isTrue();
        assertThat(awaitSent(body -> body.contains("\"chat_id\":93") && body.contains("That is all I will send you"))).isTrue();
        assertThat(accounts.settings(accounts.telegramUser(visitor).getId()).watchlistOnly()).isTrue();
        assertThat(sent.stream().filter(body -> body.contains("\"chat_id\":93") && body.contains("Signals start now"))).isEmpty();
    }

    @Test
    void aRussianTelegramIsGreetedInRussianAndToldPulseDoesNotPredict() {
        message(RUSSIAN, "/start", "ru");
        assertThat(awaitSent(body -> body.contains("\"chat_id\":88") && body.contains("Сигналы уже идут")
                && body.contains("а не куда он пойдёт"))).isTrue();

        message(RUSSIAN, "/help", "ru");
        assertThat(awaitSent(body -> body.contains("\"chat_id\":88") && body.contains("Куда пойдёт цена, он не предсказывает"))).isTrue();
    }

    @Test
    void theSiteLinksToTheBotByTheNameTelegramReportsAndToTheChannel() {
        assertThat(await(() -> !links.links().bot().isEmpty())).isTrue();

        assertThat(links.links()).isEqualTo(new TelegramLinks.Links("PulseTestBot", "pulse_test"));
    }

    @Test
    void onlyTheOwnerSeesTheSiteFunnel() {
        message(VISITOR, "/visits");

        assertThat(awaitSent(body -> body.contains("\"chat_id\":77") && body.contains("Unknown command"))).isTrue();
        assertThat(sent.stream().filter(body -> body.contains("\"chat_id\":77") && body.contains("Visits"))).isEmpty();
    }

    @Test
    void premiumIsOffByDefaultAndSellsNothing() {
        message(VISITOR, "/premium");

        assertThat(awaitSent(body -> body.contains("\"chat_id\":77") && body.contains("Premium is not on sale"))).isTrue();
        assertThat(sent.stream().filter(body -> body.contains("XTR"))).as("no invoice").isEmpty();
    }

    @Test
    void whoeverBlocksTheBotIsUnsubscribed() {
        accounts.subscribe(BLOCKED);

        fire("WIF jumps for the one who left", 2.8);

        assertThat(await(() -> accounts.telegramRecipients().stream().noneMatch(r -> r.telegramChatId() == BLOCKED))).isTrue();
    }

    @Test
    void strongSignalsReachTheChannelLaterWithALinkToTheBot() {
        fire("WIF jumps 5% in five minutes", 5.0);
        fire("WIF jumps a little", 2.2);

        assertThat(awaitSent(body -> body.contains("\"chat_id\":\"@pulse_test\"") && body.contains("WIF jumps 5%")
                && body.contains("@PulseTestBot"))).isTrue();
        assertThat(sent.stream().filter(body -> body.contains("@pulse_test") && body.contains("a little"))).isEmpty();
    }

    private void fire(String title, double value) {
        events.publishEvent(new SignalFired(new Signal(signalIds.incrementAndGet(), SignalType.PUMP, "WIFUSDT",
                System.currentTimeMillis(), 0.84, value, title, "Price 0.84.")));
    }

    private static void message(long chatId, String text) {
        message(chatId, text, null);
    }

    private static void message(long chatId, String text, String language) {
        String lang = language == null ? "" : ",\"language_code\":\"" + language + "\"";
        pendingUpdates.add("{\"update_id\":" + updateIds.incrementAndGet() + ",\"message\":{\"chat\":{\"id\":" + chatId
                + "},\"from\":{\"username\":\"u" + chatId + "\"" + lang + "},\"text\":\"" + text + "\"}}");
    }

    private static boolean awaitSent(Predicate<String> match) {
        return await(() -> sent.stream().anyMatch(match));
    }

    private static boolean await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            sleep(50);
        }
        return false;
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
