package dev.pulse.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import dev.pulse.config.PulseProperties;
import dev.pulse.depth.DensityScanner;
import dev.pulse.market.MarketStore;
import dev.pulse.market.SymbolMetrics;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.TapeDetector;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A browser that says what it shows gets those pairs at every tick and the others with every slow tick. */
class FocusedStreamTest {

    private static final int SLOW = MarketBroadcaster.REST_EVERY;

    private final JsonMapper mapper = JsonMapper.shared();
    private final MarketStore store = mock(MarketStore.class);
    private final DensityScanner density = mock(DensityScanner.class);
    private final Map<String, Browser> browsers = new HashMap<>();
    private MarketSocketHandler handler;
    private MarketBroadcaster broadcaster;

    @BeforeEach
    void setUp() {
        when(store.snapshot(anyLong())).thenReturn(List.of(row("AUSDT", 1), row("BUSDT", 1)));
        when(store.recentLiquidations(anyInt())).thenReturn(List.of());
        when(store.drainLiquidations()).thenReturn(List.of());
        when(density.latest()).thenReturn(new DensityScanner.DensityState(1, List.of(), Map.of()));
        handler = new MarketSocketHandler(store, density, mock(SignalHistory.class),
                new DefaultListableBeanFactory().getBeanProvider(TapeDetector.class), mapper,
                new PulseProperties(null, null, null, null, null, null, null, new PulseProperties.Limits(60, 10, 100, 10)));
        broadcaster = new MarketBroadcaster(store, handler, density, mapper);
    }

    @Test
    void thePairOnScreenComesAtOnceAndTheOtherWithTheSlowTick() throws Exception {
        Browser phone = open("phone");
        phone.watch("AUSDT");
        ticks(SLOW, 2, 2); // everything until the first slow tick
        phone.deltas.clear();

        tick(3, 3);
        assertThat(phone.last()).containsOnlyKeys("AUSDT");

        for (int i = 0; i < SLOW - 2; i++) {
            tick(3, 4);
        }
        assertThat(phone.deltas()).as("the pair off screen has not come yet").hasSize(1);
        tick(3, 4);
        assertThat(phone.last()).as("the slow tick").containsEntry("BUSDT", 4.0);
    }

    @Test
    void aBrowserThatSaysNothingGetsEverythingAtEveryTick() throws Exception {
        Browser old = open("old");
        ticks(SLOW, 2, 2);
        old.deltas.clear();

        tick(3, 3);

        assertThat(old.last()).containsOnlyKeys("AUSDT", "BUSDT");
    }

    /** Whatever is watched, looked away from or joined late, after a slow tick every screen agrees with the market. */
    @Test
    void nobodyDriftsFromTheMarket() throws Exception {
        java.util.Random random = new java.util.Random(3);
        Browser one = open("one");
        Browser two = open("two");
        ticks(SLOW, 1, 1);
        for (int i = 0; i < 1000; i++) {
            if (random.nextInt(3) == 0) {
                one.watch(random.nextBoolean() ? "AUSDT" : "BUSDT");
            }
            if (random.nextInt(5) == 0) {
                two.watch(random.nextBoolean() ? new String[] {"AUSDT", "BUSDT"} : new String[0]);
            }
            // two values only: prices keep going and coming back
            double a = 1 + random.nextInt(2);
            double b = 1 + random.nextInt(2);
            tick(a, b);
            if (i % SLOW == SLOW - 1) {
                assertThat(one.sees()).as("tick " + i).containsEntry("AUSDT", a).containsEntry("BUSDT", b);
                assertThat(two.sees()).as("tick " + i).containsEntry("AUSDT", a).containsEntry("BUSDT", b);
            }
        }
    }

    @Test
    void nonsenseIsIgnoredAndAFloodIsClosed() throws Exception {
        Browser odd = open("odd");
        for (String text : List.of("", "not json", "[]", "{\"watch\":1}", "{\"watch\":[1,null]}")) {
            handler.handleTextMessage(odd.session, new TextMessage(text));
        }
        tick(5, 5);
        assertThat(odd.deltas()).isNotEmpty();

        for (int i = 0; i < MarketSocketHandler.MAX_MESSAGES_A_MINUTE; i++) {
            odd.watch("AUSDT");
        }
        verify(odd.session, org.mockito.Mockito.atLeastOnce()).close(CloseStatus.POLICY_VIOLATION);
    }

    private Browser open(String id) throws IOException {
        Browser browser = new Browser(id);
        browsers.put(id, browser);
        handler.afterConnectionEstablished(browser.session);
        settle();
        return browser;
    }

    private void ticks(int n, double a, double b) {
        for (int i = 0; i < n; i++) {
            tick(a, b);
        }
    }

    private void tick(double a, double b) {
        when(store.drainChanged(anyLong())).thenReturn(List.of(row("AUSDT", a), row("BUSDT", b)));
        broadcaster.tick();
        settle();
    }

    /** Each browser is written to by its own thread: a marker through the same queue says it is done. */
    private void settle() {
        int before = marker++;
        handler.broadcast(new StreamMessage.Sparklines(Map.of("mark" + before, List.of())));
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!browsers.values().stream().allMatch(b -> b.mark.equals("mark" + before))) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("a browser did not get its messages");
            }
            Thread.onSpinWait();
        }
    }

    private int marker;

    private final class Browser {
        final WebSocketSession session = mock(WebSocketSession.class);
        final List<JsonNode> deltas = new CopyOnWriteArrayList<>();
        private final Map<String, Double> prices = new HashMap<>();
        private volatile String mark = "";

        Browser(String id) throws IOException {
            when(session.getId()).thenReturn(id);
            when(session.getHandshakeHeaders()).thenReturn(new HttpHeaders());
            when(session.getAttributes()).thenReturn(new HashMap<>());
            doAnswer(call -> {
                JsonNode message = mapper.readTree(call.<TextMessage>getArgument(0).getPayload());
                switch (message.path("type").asString()) {
                    case "delta" -> {
                        deltas.add(message);
                        message.path("rows").forEach(this::take);
                    }
                    case "snapshot" -> message.path("rows").forEach(this::take);
                    case "sparklines" -> {
                        for (String name : message.path("series").propertyNames()) {
                            mark = name;
                        }
                    }
                    default -> { }
                }
                return null;
            }).when(session).sendMessage(any());
        }

        private synchronized void take(JsonNode row) {
            if (row.has("price")) {
                prices.put(row.path("symbol").asString(), row.path("price").asDouble());
            }
        }

        synchronized Map<String, Double> sees() {
            return Map.copyOf(prices);
        }

        List<JsonNode> deltas() {
            return new ArrayList<>(deltas);
        }

        Map<String, Double> last() {
            Map<String, Double> rows = new HashMap<>();
            deltas.getLast().path("rows").forEach(r -> rows.put(r.path("symbol").asString(), r.path("price").asDouble()));
            return rows;
        }

        void watch(String... symbols) throws IOException {
            handler.handleTextMessage(session, new TextMessage(mapper.writeValueAsString(Map.of("watch", symbols))));
        }
    }

    private static SymbolMetrics row(String symbol, double price) {
        return new SymbolMetrics(symbol, price, 0.1, 0.2, 0.3, 0.4, 9.6, 1.1, 0.9, 1e9, 1.2, 1.4, 0.01, 1L, 4e8, 1.5, 0, null);
    }
}
