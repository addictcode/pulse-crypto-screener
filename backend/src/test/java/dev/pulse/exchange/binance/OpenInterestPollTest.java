package dev.pulse.exchange.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

import dev.pulse.config.PulseProperties;
import dev.pulse.market.MarketSink;
import tools.jackson.databind.json.JsonMapper;

/** Open interest is asked for every minute; an exchange that keeps us waiting must not gather a queue of polls. */
class OpenInterestPollTest {

    @Test
    void aPollDoesNotStartWhileTheLastOneIsWaiting() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        HttpServer binance = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        binance.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        binance.createContext("/", exchange -> {
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            if (path.endsWith("/exchangeInfo")) {
                body = """
                        {"symbols":[{"symbol":"WIFUSDT","baseAsset":"WIF","quoteAsset":"USDT","contractType":"PERPETUAL","status":"TRADING",
                        "underlyingType":"COIN"}]}""".getBytes(StandardCharsets.UTF_8);
            }
            if (path.endsWith("/openInterest")) {
                asked.incrementAndGet();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        binance.start();
        String url = "http://127.0.0.1:" + binance.getAddress().getPort();
        PulseProperties.Binance config = new PulseProperties.Binance(true, url, url.replace("http", "ws"), url, 1, 2_000, 10, 800, 100,
                Duration.ofMinutes(1), Duration.ofSeconds(30));
        MarketSink sink = mock(MarketSink.class);
        BinanceParser parser = new BinanceParser(JsonMapper.shared());
        BinanceAdapter adapter = new BinanceAdapter(new PulseProperties(config, null, null, null, null, null, null, null), sink, parser,
                new BinanceRestClient(RestClient.create(url), parser, 100, 100, 2_000), event -> { });
        try {
            adapter.start();
            verify(sink, timeout(5_000)).onInstruments(any());
            await(() -> asked.get() == 1);

            adapter.pollOpenInterest();
            adapter.pollOpenInterest();
            Thread.sleep(500);

            assertThat(asked).hasValue(1);

            release.countDown();
            await(() -> {
                adapter.pollOpenInterest();
                return asked.get() > 1;
            });
            assertThat(asked.get()).as("polling goes on once the answer is in").isGreaterThan(1);
        } finally {
            release.countDown();
            adapter.stop();
            binance.stop(0);
        }
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
    }
}
