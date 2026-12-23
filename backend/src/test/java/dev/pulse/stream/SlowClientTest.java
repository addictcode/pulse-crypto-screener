package dev.pulse.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import dev.pulse.config.PulseProperties;
import dev.pulse.depth.DensityScanner;
import dev.pulse.market.MarketStore;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.TapeDetector;
import tools.jackson.databind.json.JsonMapper;

/** One phone on a bad connection must not hold up the stream of everyone else. */
class SlowClientTest {

    private final CountDownLatch stuck = new CountDownLatch(1);
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final MarketSocketHandler handler = handler();

    @AfterEach
    void release() {
        stuck.countDown();
    }

    @Test
    void theOthersGetTheirMessagesWhileOneIsStuck() throws Exception {
        WebSocketSession slow = session("slow");
        WebSocketSession fast = session("fast");
        handler.afterConnectionEstablished(slow);
        handler.afterConnectionEstablished(fast);
        await(() -> received.stream().filter(m -> m.startsWith("slow")).count() >= 4 && received.stream().filter(m -> m.startsWith("fast")).count() >= 4);
        doAnswer(call -> stuck.await(20, TimeUnit.SECONDS)).when(slow).sendMessage(any());

        CompletableFuture<Void> ticks = CompletableFuture.runAsync(() -> {
            handler.broadcast(new StreamMessage.Liquidations(List.of()));
            handler.broadcast(new StreamMessage.Liquidations(List.of()));
        });

        ticks.get(3, TimeUnit.SECONDS);
        assertThat(await(() -> received.stream().filter(m -> m.startsWith("fast") && m.contains("liquidations")).count() >= 2)).isTrue();
    }

    @Test
    void aClientThatDoesNotKeepUpIsClosed() throws Exception {
        WebSocketSession slow = session("slow");
        handler.afterConnectionEstablished(slow);
        await(() -> received.size() >= 4);
        doAnswer(call -> stuck.await(20, TimeUnit.SECONDS)).when(slow).sendMessage(any());

        CompletableFuture<Void> ticks = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 13; i++) {
                handler.broadcast(new StreamMessage.Liquidations(List.of()));
                sleep(500);
            }
        });

        verify(slow, timeout(9_000)).close(any(CloseStatus.class));
        ticks.get(10, TimeUnit.SECONDS);
        assertThat(handler.hasClients()).isFalse();
    }

    @Test
    void aClientThatCannotBeWrittenToIsClosedAndNotLeftSilent() throws Exception {
        WebSocketSession broken = session("broken");
        handler.afterConnectionEstablished(broken);
        await(() -> received.size() >= 4);
        doAnswer(call -> {
            throw new IOException("broken pipe");
        }).when(broken).sendMessage(any());

        handler.broadcast(new StreamMessage.Liquidations(List.of()));

        // closed, the browser reconnects; merely forgotten, it would show frozen prices as live ones
        verify(broken, timeout(3_000)).close(any(CloseStatus.class));
    }

    private WebSocketSession session(String id) throws IOException {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        when(session.getHandshakeHeaders()).thenReturn(new HttpHeaders());
        when(session.getAttributes()).thenReturn(new HashMap<>());
        doAnswer(call -> received.add(id + " " + call.<TextMessage>getArgument(0).getPayload())).when(session).sendMessage(any());
        return session;
    }

    private static MarketSocketHandler handler() {
        MarketStore store = mock(MarketStore.class);
        when(store.snapshot(anyLong())).thenReturn(List.of());
        when(store.recentLiquidations(anyInt())).thenReturn(List.of());
        DensityScanner density = mock(DensityScanner.class);
        when(density.latest()).thenReturn(new DensityScanner.DensityState(1, List.of(), Map.of()));
        SignalHistory signals = mock(SignalHistory.class);
        return new MarketSocketHandler(store, density, signals, new DefaultListableBeanFactory().getBeanProvider(TapeDetector.class),
                JsonMapper.shared(), new PulseProperties(null, null, null, null, null, null, null, new PulseProperties.Limits(60, 10, 100, 10)));
    }

    private static boolean await(java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            sleep(20);
        }
        return false;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
