package dev.pulse.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import dev.pulse.TestcontainersConfiguration;

/** The client both exchanges are read with gives up on a server that accepts and never answers. */
@SpringBootTest(properties = {"pulse.binance.enabled=false", "pulse.signals.enabled=false"})
@Import(TestcontainersConfiguration.class)
class HttpTimeoutsIT {

    @Autowired
    private RestClient.Builder builder;

    @Test
    void aSilentServerIsGivenUpOn() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            RestClient client = builder.baseUrl("http://127.0.0.1:" + silent.getLocalPort()).build();

            CompletableFuture<Throwable> request = CompletableFuture.supplyAsync(
                    () -> catchThrowable(() -> client.get().uri("/tickers").retrieve().toBodilessEntity()));

            assertThat(request.get(25, TimeUnit.SECONDS)).isInstanceOf(ResourceAccessException.class);
        }
    }
}
