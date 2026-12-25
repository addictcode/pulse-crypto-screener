package dev.pulse.exchange.binance;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

import dev.pulse.config.PulseProperties;
import dev.pulse.market.MarketStore;
import tools.jackson.databind.json.JsonMapper;

/** Pairs come and go on Binance while Pulse runs; it follows without a restart. */
class ListingTest {

    /** How many times each pair's minute history was asked for. */
    private final Map<String, Integer> history = new ConcurrentHashMap<>();
    private final MarketStore store = new MarketStore();
    private final AtomicBoolean ready = new AtomicBoolean();
    private volatile List<String> listed = List.of("AUSDT", "BUSDT", "CUSDT", "DUSDT", "EUSDT");
    private HttpServer binance;
    private BinanceAdapter adapter;

    @BeforeEach
    void start() throws Exception {
        binance = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        binance.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        binance.createContext("/", exchange -> {
            String body = "[]";
            String path = exchange.getRequestURI().getPath();
            String query = String.valueOf(exchange.getRequestURI().getQuery());
            if (path.endsWith("/exchangeInfo")) {
                body = listed.stream().map(s -> """
                        {"symbol":"%s","baseAsset":"%s","quoteAsset":"USDT","contractType":"PERPETUAL","status":"TRADING","underlyingType":"COIN"}"""
                        .formatted(s, s.replace("USDT", ""))).collect(Collectors.joining(",", "{\"symbols\":[", "]}"));
            } else if (path.endsWith("/klines") && query.contains("interval=1m")) {
                history.merge(query.replaceAll(".*symbol=([A-Z]+).*", "$1"), 1, Integer::sum);
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        binance.start();
        String url = "http://127.0.0.1:" + binance.getAddress().getPort();
        // three streams market-wide and five pairs fill the first connection exactly
        PulseProperties.Binance config = new PulseProperties.Binance(true, url, url.replace("http", "ws"), url, 1, 2_000, 10, 8, 100,
                Duration.ofMinutes(1), Duration.ofSeconds(30));
        BinanceParser parser = new BinanceParser(JsonMapper.shared());
        adapter = new BinanceAdapter(new PulseProperties(config, null, null, null, null, null, null, null), store, parser,
                new BinanceRestClient(RestClient.create(url), parser, 100, 100, 2_000), event -> ready.set(true));
        adapter.start();
        assertThat(await(ready::get)).isTrue();
    }

    @AfterEach
    void stop() {
        adapter.stop();
        binance.stop(0);
    }

    @Test
    void aNewPairGetsItsStreamAndHistoryAndADelistedOneLeaves() {
        listed = List.of("BUSDT", "CUSDT", "DUSDT", "EUSDT", "NEWUSDT", "OTHERUSDT");

        adapter.refreshInstruments();

        assertThat(store.symbols()).containsExactlyInAnyOrderElementsOf(listed);
        assertThat(store.drainDelisted()).containsExactly("AUSDT");
        assertThat(adapter.streams("AUSDT")).isFalse();
        assertThat(adapter.streams("NEWUSDT")).isTrue();
        assertThat(adapter.streams("OTHERUSDT")).as("one took the place of the delisted pair, the other a new connection").isTrue();
        assertThat(adapter.status().connections()).isEqualTo(2);
        assertThat(await(() -> history.containsKey("NEWUSDT") && history.containsKey("OTHERUSDT"))).isTrue();
        assertThat(history.get("BUSDT")).as("the others are not loaded again").isEqualTo(1);
        assertThat(await(() -> adapter.status().historyLoaded() == 6)).isTrue();
    }

    @Test
    void anAnswerWithoutHalfTheMarketIsNotAMassDelisting() {
        listed = List.of("AUSDT", "BUSDT");

        adapter.refreshInstruments();

        assertThat(store.symbols()).hasSize(5);
        assertThat(store.drainDelisted()).isEmpty();
        assertThat(adapter.streams("EUSDT")).isTrue();
    }

    private static boolean await(BooleanSupplier condition) {
        for (int i = 0; i < 200; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
