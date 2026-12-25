package dev.pulse.market;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * In-memory picture of the market, fed by exchange adapters and read by the broadcaster.
 * Tracks which symbols changed since the last read so the frontend only receives deltas.
 */
@Component
public class MarketStore implements MarketSink {

    private static final Logger log = LoggerFactory.getLogger(MarketStore.class);

    private static final int RECENT_LIQUIDATIONS = 100;

    private final Map<String, SymbolState> states = new ConcurrentHashMap<>();
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final Queue<Liquidation> pendingLiquidations = new ConcurrentLinkedQueue<>();
    private final Queue<String> pendingDelisted = new ConcurrentLinkedQueue<>();
    private final Deque<Liquidation> recentLiquidations = new ArrayDeque<>();
    private final LiquidationTally tally = new LiquidationTally(System.currentTimeMillis());
    private volatile long outlierLoggedAt;
    private volatile Liveness.Mood mood;

    @Override
    public void onInstruments(List<Instrument> instruments) {
        Set<String> listed = ConcurrentHashMap.newKeySet();
        for (Instrument instrument : instruments) {
            listed.add(instrument.symbol());
            states.computeIfAbsent(instrument.symbol(), SymbolState::new);
        }
        for (String symbol : List.copyOf(states.keySet())) {
            if (!listed.contains(symbol)) {
                states.remove(symbol);
                pendingDelisted.add(symbol);
            }
        }
    }

    /** Pairs the exchange took away since the previous call; the pages still show them until told. */
    public List<String> drainDelisted() {
        List<String> drained = new ArrayList<>();
        String next;
        while ((next = pendingDelisted.poll()) != null) {
            drained.add(next);
        }
        return drained;
    }

    @Override
    public void onTicker(TickerUpdate ticker) {
        update(ticker.symbol(), s -> held(ticker.symbol(), ticker.lastPrice(), s.applyTicker(ticker)));
    }

    @Override
    public void onMarkPrice(MarkPriceUpdate markPrice) {
        update(markPrice.symbol(), s -> s.applyMarkPrice(markPrice));
    }

    @Override
    public void onCandle(String symbol, Candle candle) {
        update(symbol, s -> held(symbol, candle.close(), s.applyCandle(candle)));
    }

    /** A held-back price is worth a line in the log, at most once a minute: a flood means a broken stream. */
    private void held(String symbol, double price, boolean taken) {
        if (taken) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - outlierLoggedAt >= 60_000) {
            outlierLoggedAt = now;
            log.warn("Held back an outlier price for {}: {} (the next update decides; {} dropped so far)", symbol, price, rejectedPrices());
        }
    }

    @Override
    public List<String> takeCandleGaps(int max) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, SymbolState> e : states.entrySet()) {
            if (out.size() >= max) {
                break;
            }
            if (e.getValue().takeGap()) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    /** Streamed prices dropped as outliers since start, over all pairs (SymbolState#plausible). */
    public long rejectedPrices() {
        return states.values().stream().mapToLong(SymbolState::rejectedPrices).sum();
    }

    @Override
    public void onCandleHistory(String symbol, List<Candle> candles) {
        update(symbol, s -> s.applyCandleHistory(candles));
    }

    @Override
    public void onDayHistory(String symbol, List<Candle> candles) {
        update(symbol, s -> s.applyDayHistory(candles));
    }

    @Override
    public void onOpenInterest(String symbol, double contracts, long time) {
        update(symbol, s -> s.applyOpenInterest(contracts, time));
    }

    @Override
    public void onLiquidation(Liquidation liquidation) {
        if (update(liquidation.symbol(), s -> s.applyLiquidation(liquidation))) {
            pendingLiquidations.add(liquidation);
            tally.add(liquidation);
            synchronized (recentLiquidations) {
                recentLiquidations.addFirst(liquidation);
                while (recentLiquidations.size() > RECENT_LIQUIDATIONS) {
                    recentLiquidations.pollLast();
                }
            }
        }
    }

    /** Last traded price, or null for a symbol that is not listed or has not traded yet. */
    public Double price(String symbol) {
        SymbolState state = states.get(symbol);
        return state == null || state.price() <= 0 ? null : state.price();
    }

    public double volume24h(String symbol) {
        SymbolState state = states.get(symbol);
        return state == null ? 0 : state.quoteVolume24h();
    }

    /** The whole market against its usual hour; empty until most of the traded pairs have a day behind them. */
    public Optional<Liveness> liveness() {
        double moved = 0;
        double usual = 0;
        int traded = 0;
        int known = 0;
        for (SymbolState state : states.values()) {
            if (state.quoteVolume24h() < Liveness.MIN_VOLUME) {
                continue;
            }
            traded++;
            double[] hour = state.hourAgainstUsual();
            if (hour != null) {
                moved += hour[0];
                usual += hour[1];
                known++;
            }
        }
        if (known < Liveness.MIN_PAIRS || known * 2 < traded) {
            return Optional.empty();
        }
        double times = moved / usual;
        mood = Liveness.mood(times, mood);
        return Optional.of(new Liveness(Math.round(times * 10) / 10.0, mood, known));
    }

    /** USD liquidated across the market since {@code from}, by hour; see {@link LiquidationTally}. */
    public LiquidationTally.Totals liquidatedSince(long from) {
        return tally.since(from);
    }

    /** USD liquidated in the last 5 minutes as [longs, shorts]. */
    public double[] liquidationsBySide(String symbol) {
        SymbolState state = states.get(symbol);
        return state == null ? new double[2] : state.liquidationsBySide(System.currentTimeMillis());
    }

    public Double volumePerMinute(String symbol, int minutes) {
        SymbolState state = states.get(symbol);
        return state == null ? null : state.volumePerMinute(minutes);
    }

    /** Most traded symbols first; the depth feed keeps order books only for these. */
    public List<String> topByVolume(int limit) {
        return states.entrySet().stream()
                .sorted(Comparator.comparingDouble((Map.Entry<String, SymbolState> e) -> e.getValue().quoteVolume24h()).reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }

    public boolean isListed(String symbol) {
        return states.containsKey(symbol);
    }

    public List<String> symbols() {
        return states.keySet().stream().sorted().toList();
    }

    /** One pair; empty when it is not listed or has not traded yet. */
    public Optional<SymbolMetrics> metrics(String symbol, long now) {
        SymbolState state = states.get(symbol);
        return state == null || state.price() <= 0 ? Optional.empty() : Optional.of(state.toMetrics(now));
    }

    public List<SymbolMetrics> snapshot(long now) {
        return states.values().stream()
                .map(s -> s.toMetrics(now))
                .sorted(Comparator.comparingDouble(SymbolMetrics::vol24h).reversed())
                .toList();
    }

    /**
     * Metrics for every symbol that changed since the previous call.
     */
    public List<SymbolMetrics> drainChanged(long now) {
        List<SymbolMetrics> changed = new ArrayList<>(dirty.size());
        for (String symbol : List.copyOf(dirty)) {
            dirty.remove(symbol);
            SymbolState state = states.get(symbol);
            if (state != null) {
                changed.add(state.toMetrics(now));
            }
        }
        return changed;
    }

    public List<Liquidation> drainLiquidations() {
        List<Liquidation> drained = new ArrayList<>();
        Liquidation next;
        while ((next = pendingLiquidations.poll()) != null) {
            drained.add(next);
        }
        return drained;
    }

    public List<Liquidation> recentLiquidations(int limit) {
        synchronized (recentLiquidations) {
            return recentLiquidations.stream().limit(limit).toList();
        }
    }

    public Map<String, List<Double>> sparklines(int points) {
        Map<String, List<Double>> sparks = new LinkedHashMap<>();
        states.forEach((symbol, state) -> sparks.put(symbol, state.sparkline(points)));
        return sparks;
    }

    /** The same for a few pairs only; pairs not listed here are left out. */
    public Map<String, List<Double>> sparklines(Collection<String> symbols, int points) {
        Map<String, List<Double>> sparks = new LinkedHashMap<>();
        for (String symbol : symbols) {
            SymbolState state = states.get(symbol);
            if (state != null) {
                sparks.put(symbol, state.sparkline(points));
            }
        }
        return sparks;
    }

    private boolean update(String symbol, Consumer<SymbolState> change) {
        SymbolState state = states.get(symbol);
        if (state == null) {
            return false; // not a listed USDT perpetual, ignore
        }
        change.accept(state);
        dirty.add(symbol);
        return true;
    }
}
