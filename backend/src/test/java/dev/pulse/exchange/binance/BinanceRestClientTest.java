package dev.pulse.exchange.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/** What happens to requests while Binance has banned the address for a while. */
class BinanceRestClientTest {

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer binance;
    private BinanceRestClient rest;

    @BeforeEach
    void startBinance() throws IOException {
        binance = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        binance.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", "3600");
            exchange.sendResponseHeaders(418, -1);
            exchange.close();
        });
        binance.start();
        rest = new BinanceRestClient(RestClient.create("http://127.0.0.1:" + binance.getAddress().getPort()),
                new BinanceParser(JsonMapper.shared()), 50, 50, 2_000);
    }

    @AfterEach
    void stopBinance() {
        binance.stop(0);
    }

    @Test
    void aVisitorIsNotLeftWaitingOutTheBan() throws Exception {
        assertThatThrownBy(() -> rest.chartKlines("BTCUSDT", "5m", 499)).isInstanceOf(HttpClientErrorException.class);

        Throwable second = CompletableFuture.supplyAsync(() -> catchThrowable(() -> rest.chartKlines("ETHUSDT", "5m", 499)))
                .get(5, TimeUnit.SECONDS);

        assertThat(second).isNotNull();
        assertThat(requests).as("the ban is respected").hasValue(1);
    }
}
