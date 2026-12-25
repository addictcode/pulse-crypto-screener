package dev.pulse.stream;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.pulse.depth.DensityScanner;
import dev.pulse.market.Liquidation;
import dev.pulse.market.MarketStore;
import dev.pulse.market.SymbolMetrics;
import tools.jackson.databind.json.JsonMapper;

/**
 * Batches market changes into fixed ticks. Pushing every exchange event individually
 * would mean thousands of messages per second; a 500 ms tick keeps the table live
 * while sending each changed row at most twice a second.
 */
@Component
public class MarketBroadcaster {

    /** At the default 500 ms tick, whole rows every 30 seconds. */
    static final int KEYFRAME_EVERY = 60;
    /**
     * Pairs that are not on a browser's screen go to it every tenth tick, five seconds. The table
     * sorts and filters over all of them, so they cannot be left out, but it sorts itself anew
     * every five seconds (RESORT_EVERY_MS in screener.ts), so nothing is seen later than before.
     */
    static final int REST_EVERY = 10;
    /**
     * The wall list goes out whole, and every wall's age and distance change each second, so a
     * diff would still be the whole list. It was a third of the stream; walls within 5% of the
     * price do not need a fresher picture than every three seconds.
     */
    static final long WALLS_EVERY_MS = 3_000;

    private final MarketStore store;
    private final MarketSocketHandler sockets;
    private final DensityScanner density;
    private final RowDiffer differ;
    /** The slow lane's own memory: what it sent last is five seconds old, not half a second. */
    private final RowDiffer restDiffer;
    private final JsonMapper mapper;
    private final Map<String, SymbolMetrics> sinceRest = new HashMap<>();
    private int ticks;
    private long lastWallsTs;

    public MarketBroadcaster(MarketStore store, MarketSocketHandler sockets, DensityScanner density, JsonMapper mapper) {
        this.store = store;
        this.sockets = sockets;
        this.density = density;
        this.mapper = mapper;
        this.differ = new RowDiffer(mapper, KEYFRAME_EVERY);
        this.restDiffer = new RowDiffer(mapper, KEYFRAME_EVERY / REST_EVERY);
    }

    @Scheduled(fixedRateString = "${pulse.stream.broadcast-interval-ms}")
    void tick() {
        long now = System.currentTimeMillis();
        // drain even without clients so a client that connects later does not get a stale burst
        List<SymbolMetrics> changed = store.drainChanged(now);
        List<Liquidation> liquidations = store.drainLiquidations();
        List<String> gone = store.drainDelisted();
        if (!sockets.hasClients()) {
            differ.reset();
            restDiffer.reset();
            sinceRest.clear();
            return;
        }
        if (!gone.isEmpty()) {
            differ.forget(gone);
            restDiffer.forget(gone);
            sinceRest.keySet().removeAll(gone);
            sockets.broadcast(new StreamMessage.Gone(gone));
        }
        changed.forEach(row -> sinceRest.put(row.symbol(), row));
        DeltaFrame rest = null;
        if (++ticks % REST_EVERY == 0) {
            rest = new DeltaFrame(now, restDiffer.diff(List.copyOf(sinceRest.values())), mapper);
            sinceRest.clear();
        }
        sockets.rows(new DeltaFrame(now, differ.diff(changed), mapper), rest);
        if (!liquidations.isEmpty()) {
            sockets.broadcast(new StreamMessage.Liquidations(liquidations));
        }
        DensityScanner.DensityState walls = density.latest();
        if (walls.ts() != lastWallsTs && walls.ts() - lastWallsTs >= WALLS_EVERY_MS) {
            lastWallsTs = walls.ts();
            sockets.broadcast(new StreamMessage.Walls(walls.ts(), walls.walls(), walls.coverage()));
        }
    }

    @Scheduled(fixedRate = 60_000, initialDelay = 60_000)
    void sparklines() {
        if (sockets.hasClients()) {
            sockets.broadcast(new StreamMessage.Sparklines(store.sparklines(24)));
        }
    }
}
