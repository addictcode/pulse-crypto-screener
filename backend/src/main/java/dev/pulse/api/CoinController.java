package dev.pulse.api;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import dev.pulse.market.MarketStore;
import dev.pulse.market.SymbolMetrics;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.status.FeedAge;
import lombok.RequiredArgsConstructor;

/**
 * {@code GET /api/coin?symbol=BTCUSDT}: one coin for its page, polled every few seconds. The numbers
 * come from memory; the coin's events come from the database at most every {@link #EVENTS_TTL_MS}.
 */
@RestController
@RequiredArgsConstructor
public class CoinController {

    static final int EVENTS = 20;
    static final long EVENTS_TTL_MS = 10_000;

    /** @param feedAge milliseconds since the exchange's newest frame, as in the summary */
    public record Coin(SymbolMetrics row, List<Signal> signals, Long feedAge) {
    }

    private record Events(long at, List<Signal> signals) {
    }

    private final MarketStore market;
    private final SignalHistory history;
    private final FeedAge feed;
    /** Only listed pairs get in, so it cannot grow past the exchange's list. */
    private final Map<String, Events> events = new ConcurrentHashMap<>();

    @GetMapping("/api/coin")
    public Coin coin(@RequestParam String symbol) {
        long now = System.currentTimeMillis();
        SymbolMetrics row = market.metrics(symbol, now).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Events known = events.get(symbol);
        if (known == null || now - known.at() >= EVENTS_TTL_MS) {
            known = new Events(now, history.recentFor(symbol, EVENTS));
            events.put(symbol, known);
        }
        return new Coin(row, known.signals(), feed.at(now));
    }
}
