package dev.pulse.stream;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import dev.pulse.config.ClientAddress;
import dev.pulse.config.PulseProperties;
import dev.pulse.depth.DensityScanner;
import dev.pulse.market.MarketStore;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.TapeDetector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Read-only market feed: a snapshot on connect and deltas afterwards. The one thing a client may
 * say is which pairs it has on screen, {@code {"watch":["BTCUSDT"]}}; see {@link Focus}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MarketSocketHandler extends TextWebSocketHandler {

    private static final String ADDRESS = "pulse.address";
    /** More pairs than any screen shows; the rest of a longer list is ignored. */
    static final int MAX_WATCHED = 120;
    /** The page says it at most twice a second; far more than that is not our page. */
    static final int MAX_MESSAGES_A_MINUTE = 240;

    private final MarketStore store;
    private final DensityScanner density;
    private final SignalHistory signals;
    private final ObjectProvider<TapeDetector> tape;
    private final JsonMapper mapper;
    private final PulseProperties properties;
    private final StreamStats stats = new StreamStats(System.currentTimeMillis());
    private final Map<String, StreamClient> clients = new ConcurrentHashMap<>();
    private final Map<String, Integer> perAddress = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        InetSocketAddress remote = session.getRemoteAddress();
        String address = ClientAddress.of(session.getHandshakeHeaders(), remote == null ? null : remote.getHostString());
        if (!admit(address)) {
            // turned away before the snapshot, which is the expensive half megabyte
            log.debug("stream full for {}", address);
            stats.refused();
            session.close(CloseStatus.SERVICE_OVERLOAD);
            return;
        }
        session.getAttributes().put(ADDRESS, address);
        StreamClient client = new StreamClient(session, stats, () -> clients.remove(session.getId()));
        clients.put(session.getId(), client);
        stats.watching(clients.size());
        client.start();
        long now = System.currentTimeMillis();
        send(client, new StreamMessage.Snapshot(now, store.snapshot(now), store.recentLiquidations(50)));
        send(client, new StreamMessage.Sparklines(store.sparklines(24)));
        DensityScanner.DensityState walls = density.latest();
        send(client, new StreamMessage.Walls(walls.ts(), walls.walls(), walls.coverage()));
        send(client, new StreamMessage.Signals(signals.recent(30)));
        TapeDetector detector = tape.getIfAvailable();
        if (detector != null) {
            send(client, new StreamMessage.Tape(detector.recent(80)));
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        StreamClient client = clients.get(session.getId());
        if (client == null) {
            return;
        }
        if (!client.mayTalk(System.currentTimeMillis(), MAX_MESSAGES_A_MINUTE)) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        Set<String> watched = watched(message.getPayload());
        if (watched != null) {
            client.focus().on(watched);
        }
    }

    /** The pairs named in the message, or null when it is not one of ours. */
    private Set<String> watched(String payload) {
        JsonNode list;
        try {
            list = mapper.readTree(payload).path("watch");
        } catch (JacksonException e) {
            return null;
        }
        if (!list.isArray()) {
            return null;
        }
        Set<String> symbols = new HashSet<>();
        for (JsonNode symbol : list) {
            if (symbols.size() == MAX_WATCHED) {
                break;
            }
            if (symbol.isString()) {
                symbols.add(symbol.asString());
            }
        }
        return symbols;
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        StreamClient client = clients.get(session.getId());
        if (client != null) {
            client.stop();
        }
        // the attribute goes with the first release, so a session is never counted out twice
        release((String) session.getAttributes().remove(ADDRESS));
    }

    /** Counts the client in if there is room for it, overall and from its address. */
    boolean admit(String address) {
        PulseProperties.Limits limits = properties.limits();
        if (clients.size() >= limits.streamClients()) {
            return false;
        }
        boolean[] admitted = {false};
        perAddress.compute(address, (k, n) -> {
            int count = n == null ? 0 : n;
            if (count >= limits.streamClientsPerAddress()) {
                return n;
            }
            admitted[0] = true;
            return count + 1;
        });
        return admitted[0];
    }

    void release(String address) {
        if (address != null) {
            perAddress.computeIfPresent(address, (k, n) -> n > 1 ? n - 1 : null);
        }
    }

    /**
     * @param refused browsers turned away since the start: no room, overall or for their address
     * @param dropped browsers cut off since the start: they could not keep up or were gone
     */
    public record Load(int watching, int peak, int limit, long refused, long dropped, StreamStats.Recent recent) {
    }

    public Load load(long now) {
        return new Load(clients.size(), stats.peakClients(), properties.limits().streamClients(), stats.refusedClients(),
                stats.droppedClients(), stats.recent(now));
    }

    public boolean hasClients() {
        return !clients.isEmpty();
    }

    public void broadcast(StreamMessage message) {
        if (clients.isEmpty()) {
            return;
        }
        TextMessage text = new TextMessage(mapper.writeValueAsString(message));
        clients.values().forEach(client -> client.send(text));
    }

    /**
     * This tick's rows, to each client what it needs.
     *
     * @param fast what changed since the previous tick
     * @param rest what changed since the previous slow tick, or null when this is not one
     */
    void rows(DeltaFrame fast, DeltaFrame rest) {
        TextMessage everything = fast.isEmpty() ? null : new TextMessage(fast.all());
        TextMessage slow = rest == null || rest.isEmpty() ? null : new TextMessage(rest.all());
        for (StreamClient client : clients.values()) {
            Set<String> onScreen = client.focus().fast();
            if (onScreen == null) {
                offer(client, everything);
            } else {
                String mine = fast.only(onScreen);
                offer(client, mine == null ? null : new TextMessage(mine));
                // on a slow tick both: a price that came back to where the last slow tick left it
                // is no change there, but the browser has seen it leave
                offer(client, slow);
            }
            if (rest != null) {
                client.focus().settle();
            }
        }
    }

    private static void offer(StreamClient client, TextMessage message) {
        if (message != null) {
            client.send(message);
        }
    }

    private void send(StreamClient client, StreamMessage message) {
        client.send(new TextMessage(mapper.writeValueAsString(message)));
    }
}
