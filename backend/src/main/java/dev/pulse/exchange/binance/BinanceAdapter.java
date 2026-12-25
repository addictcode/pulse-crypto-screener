package dev.pulse.exchange.binance;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.pulse.config.PulseProperties;
import dev.pulse.exchange.ExchangeAdapter;
import dev.pulse.exchange.ExchangeStatus;
import dev.pulse.market.Candle;
import dev.pulse.market.Instrument;
import dev.pulse.market.MarketSink;
import dev.pulse.market.Positioning;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Binance USDT-M futures. Startup order matters: streams open before the candle history
 * loads, so nothing that happens during the (rate limited) bootstrap is lost; the store
 * merges both sources.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "pulse.binance", name = "enabled", havingValue = "true", matchIfMissing = true)
public class BinanceAdapter implements ExchangeAdapter {

    /** Five 5-minute points: always at least one 15 minutes old. */
    private static final int OPEN_INTEREST_HISTORY_POINTS = 5;
    private static final List<String> MARKET_WIDE_STREAMS = List.of("!ticker@arr", "!markPrice@arr@1s", "!forceOrder@arr");

    private final PulseProperties.Binance config;
    private final MarketSink sink;
    private final BinanceParser parser;
    private final BinanceRestClient rest;
    private final HttpClient http = HttpClient.newHttpClient();
    private final List<BinanceStreamConnection> connections = new CopyOnWriteArrayList<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<String> historyLoaded = ConcurrentHashMap.newKeySet();
    private final AtomicInteger openInterestPending = new AtomicInteger();

    private volatile List<Instrument> instruments = List.of();
    /** The first load is over; before that a changed list would race with it. */
    private volatile boolean bootstrapped;
    private volatile Map<String, Integer> fundingHours = Map.of();

    private final ApplicationEventPublisher events;

    BinanceAdapter(PulseProperties properties, MarketSink sink, BinanceParser parser, BinanceRestClient rest,
                   ApplicationEventPublisher events) {
        this.config = properties.binance();
        this.sink = sink;
        this.parser = parser;
        this.rest = rest;
        this.events = events;
    }

    @Override
    public String name() {
        return "binance";
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        workers.submit(this::bootstrap);
    }

    private void bootstrap() {
        try {
            instruments = rest.instruments();
            sink.onInstruments(instruments);
            log.info("Binance: {} USDT perpetuals", instruments.size());

            rest.tickers().forEach(sink::onTicker);
            rest.premiumIndex().forEach(sink::onMarkPrice);
            openStreams();
            refreshFundingIntervals();
            loadHistory();
            loadOpenInterestHistory();
            loadDayHistory();
            pollOpenInterest();
            bootstrapped = true;
            // the depth feed waits for this: its snapshots are expensive and should not compete with history
            events.publishEvent(new BinanceBootstrapped());
        } catch (RuntimeException e) {
            log.error("Binance bootstrap failed, retrying in 30 s", e);
            sleep(Duration.ofSeconds(30));
            workers.submit(this::bootstrap);
        }
    }

    /** Fewer pairs than this share of the known ones is a broken answer, not a mass delisting. */
    static final double PLAUSIBLE_SHARE = 0.8;

    /**
     * Binance lists a new contract every few days and takes some away, and the first hours of a new
     * one are its liveliest. The list is one light request, so it is asked for every few minutes:
     * a new pair gets its stream and history, one that is gone leaves, and nobody else's stream is
     * touched.
     */
    @Scheduled(fixedDelayString = "${pulse.binance.listing-poll:5m}", initialDelayString = "${pulse.binance.listing-poll:5m}")
    void refreshInstruments() {
        if (!bootstrapped) {
            return;
        }
        List<Instrument> known = instruments;
        List<Instrument> listed;
        try {
            listed = rest.instruments();
        } catch (RuntimeException e) {
            log.warn("Binance: the list of pairs failed, keeping the known one: {}", e.getMessage());
            return;
        }
        if (listed.size() < known.size() * PLAUSIBLE_SHARE) {
            log.warn("Binance: {} pairs listed, {} known: not taken at its word", listed.size(), known.size());
            return;
        }
        Set<String> before = symbols(known);
        Set<String> after = symbols(listed);
        List<Instrument> added = listed.stream().filter(i -> !before.contains(i.symbol())).toList();
        List<String> gone = before.stream().filter(s -> !after.contains(s)).toList();
        if (added.isEmpty() && gone.isEmpty()) {
            return;
        }
        instruments = listed;
        historyLoaded.removeAll(gone);
        sink.onInstruments(listed);
        connections.forEach(c -> c.unsubscribe(gone.stream().map(BinanceAdapter::klines).toList()));
        subscribe(added.stream().map(i -> klines(i.symbol())).toList());
        log.info("Binance: pairs listed: {}, delisted: {}", added.stream().map(Instrument::symbol).toList(), gone);
        for (Instrument instrument : added) {
            workers.submit(() -> {
                loadCandles(instrument.symbol());
                loadDay(instrument.symbol());
                loadOpenInterest(instrument.symbol());
            });
        }
        if (!added.isEmpty()) {
            workers.submit(this::refreshFundingIntervals);
        }
    }

    /** Into connections that have room, and new ones only for what does not fit. */
    private void subscribe(List<String> streams) {
        List<String> left = new ArrayList<>(streams);
        for (BinanceStreamConnection connection : connections) {
            int room = Math.min(left.size(), config.maxStreamsPerConnection() - connection.streamCount());
            if (room > 0) {
                List<String> part = left.subList(0, room);
                connection.subscribe(List.copyOf(part));
                part.clear();
            }
        }
        if (!left.isEmpty()) {
            open(left);
        }
    }

    boolean streams(String symbol) {
        return connections.stream().anyMatch(c -> c.carries(klines(symbol)));
    }

    private static String klines(String symbol) {
        return symbol.toLowerCase(Locale.ROOT) + "@kline_1m";
    }

    private static Set<String> symbols(List<Instrument> instruments) {
        return instruments.stream().map(Instrument::symbol).collect(Collectors.toSet());
    }

    private void openStreams() {
        // a bootstrap that failed halfway starts over: its connections must not stay beside the new ones
        connections.forEach(BinanceStreamConnection::stop);
        connections.clear();
        List<String> streams = new ArrayList<>(MARKET_WIDE_STREAMS);
        instruments.forEach(i -> streams.add(klines(i.symbol())));
        open(streams);
    }

    private void open(List<String> streams) {
        URI uri = URI.create(config.streamUrl());
        int perConnection = config.maxStreamsPerConnection();
        for (int from = 0, n = connections.size(); from < streams.size(); from += perConnection, n++) {
            List<String> shard = streams.subList(from, Math.min(streams.size(), from + perConnection));
            BinanceStreamConnection connection = new BinanceStreamConnection("binance-" + n, http, uri, shard,
                    frame -> parser.dispatch(frame, sink));
            connections.add(connection);
            connection.start();
        }
    }

    private void loadHistory() {
        long started = System.currentTimeMillis();
        List<Future<?>> pending = new ArrayList<>();
        for (Instrument instrument : instruments) {
            pending.add(workers.submit(() -> loadCandles(instrument.symbol())));
        }
        awaitAll(pending);
        log.info("Binance: candle history for {} symbols in {} s", historyLoaded.size(), (System.currentTimeMillis() - started) / 1000);
    }

    private void loadCandles(String symbol) {
        try {
            sink.onCandleHistory(symbol, rest.historyKlines(symbol, config.klineHistory()));
            historyLoaded.add(symbol);
        } catch (RuntimeException e) {
            log.warn("Binance: klines for {} failed: {}", symbol, e.getMessage());
        }
    }

    private static void awaitAll(List<Future<?>> pending) {
        for (Future<?> future : pending) {
            try {
                future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException e) {
                // already logged inside the task
            }
        }
    }

    /** What an hour of each pair usually is: without it "waking up" would be empty for the first half a day. */
    private void loadDayHistory() {
        List<Future<?>> pending = new ArrayList<>();
        for (Instrument instrument : instruments) {
            pending.add(workers.submit(() -> loadDay(instrument.symbol())));
        }
        awaitAll(pending);
        log.info("Binance: a day of history loaded");
    }

    private void loadDay(String symbol) {
        try {
            sink.onDayHistory(symbol, rest.dayKlines(symbol));
        } catch (RuntimeException e) {
            log.debug("Binance: a day of klines for {} failed: {}", symbol, e.getMessage());
        }
    }

    /**
     * Seeds each symbol with the last ~20 minutes of 5-minute open interest. Without it the
     * "OI 15m" column and the open interest signal stay empty for the first quarter of an hour.
     */
    private void loadOpenInterestHistory() {
        List<Future<?>> pending = new ArrayList<>();
        for (Instrument instrument : instruments) {
            pending.add(workers.submit(() -> loadOpenInterest(instrument.symbol())));
        }
        awaitAll(pending);
        log.info("Binance: open interest history loaded");
    }

    private void loadOpenInterest(String symbol) {
        try {
            rest.openInterestHistory(symbol, OPEN_INTEREST_HISTORY_POINTS)
                    .forEach(p -> sink.onOpenInterest(symbol, p.contracts(), p.time()));
        } catch (RuntimeException e) {
            log.debug("Binance: open interest history for {} failed: {}", symbol, e.getMessage());
        }
    }

    /**
     * Open interest has no market-wide stream, so it is polled. The rate limiter spreads
     * the requests; a full pass over ~500 symbols takes well under the poll interval.
     */
    @Scheduled(fixedDelayString = "${pulse.binance.open-interest-poll}", initialDelayString = "${pulse.binance.open-interest-poll}")
    void pollOpenInterest() {
        if (openInterestPending.get() > 0) {
            return; // the last pass is still waiting, e.g. out a ban: another one on top would only pile up
        }
        long now = System.currentTimeMillis();
        List<Instrument> polled = instruments;
        openInterestPending.addAndGet(polled.size());
        for (Instrument instrument : polled) {
            workers.submit(() -> {
                try {
                    sink.onOpenInterest(instrument.symbol(), rest.openInterest(instrument.symbol()), now);
                } catch (RuntimeException e) {
                    log.debug("Binance: open interest for {} failed: {}", instrument.symbol(), e.getMessage());
                } finally {
                    openInterestPending.decrementAndGet();
                }
            });
        }
    }

    /** Binance moves contracts between 8, 4 and 1 hour funding now and then. */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    void refreshFundingIntervals() {
        try {
            fundingHours = rest.fundingIntervals();
        } catch (RuntimeException e) {
            log.warn("Binance: funding intervals failed, keeping the previous ones: {}", e.getMessage());
        }
    }

    @Override
    public int fundingIntervalHours(String symbol) {
        return fundingHours.getOrDefault(symbol, 8);
    }

    @Scheduled(fixedDelay = 10_000)
    void watchdog() {
        connections.forEach(c -> c.restartIfStale(config.staleAfter()));
    }

    /** Pairs filled in from REST per round: 40 × weight 4 every 20 s is 480 of the 2400 a minute. */
    static final int GAPS_PER_ROUND = 40;

    /**
     * After the stream dropped, the minutes it missed are holes in every pair's candles, and the
     * 5-minute and hour changes are computed across them. The missing history comes back from REST,
     * a few dozen pairs at a time; a long outage of all 530 pairs is whole again in about five minutes.
     */
    @Scheduled(fixedDelay = 20_000, initialDelay = 60_000)
    void fillCandleGaps() {
        if (historyLoaded.isEmpty()) {
            return; // still starting: the full history load is on its way
        }
        List<String> symbols = sink.takeCandleGaps(GAPS_PER_ROUND);
        if (symbols.isEmpty()) {
            return;
        }
        List<Future<?>> pending = new ArrayList<>();
        for (String symbol : symbols) {
            pending.add(workers.submit(() -> {
                try {
                    sink.onCandleHistory(symbol, rest.historyKlines(symbol, config.klineHistory()));
                } catch (RuntimeException e) {
                    log.debug("Binance: refilling klines for {} failed: {}", symbol, e.getMessage());
                }
                loadDay(symbol); // the outage may have been longer than the minutes above reach
            }));
        }
        awaitAll(pending);
        log.info("Binance: filled in missed candles of {} pairs from REST", symbols.size());
    }

    @Override
    public List<Candle> candles(String symbol, String interval, int limit) {
        return rest.chartKlines(symbol, interval, limit);
    }

    /** Five independent requests; in parallel the answer takes as long as the slowest one. */
    @Override
    public Positioning positioning(String symbol, String period, int limit) {
        var openInterest = workers.submit(() -> rest.statistic("openInterestHist", symbol, period, limit, "sumOpenInterestValue"));
        var accounts = workers.submit(() -> rest.statistic("globalLongShortAccountRatio", symbol, period, limit, "longShortRatio"));
        var top = workers.submit(() -> rest.statistic("topLongShortPositionRatio", symbol, period, limit, "longShortRatio"));
        var taker = workers.submit(() -> rest.statistic("takerlongshortRatio", symbol, period, limit, "buySellRatio"));
        var funding = workers.submit(() -> rest.fundingHistory(symbol, Math.min(limit, 200)));
        return new Positioning(join(openInterest), join(accounts), join(top), join(taker), join(funding));
    }

    @Override
    public List<Positioning.Point> openInterest(String symbol, String period, int limit) {
        return rest.statistic("openInterestHist", symbol, period, limit, "sumOpenInterestValue");
    }

    private static List<Positioning.Point> join(Future<List<Positioning.Point>> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (ExecutionException e) {
            return List.of();
        }
    }

    @Override
    public ExchangeStatus status() {
        Long lastFrame = connections.stream().mapToLong(BinanceStreamConnection::lastFrameAt).filter(t -> t > 0).boxed()
                .max(Long::compare).orElse(null);
        int open = (int) connections.stream().filter(BinanceStreamConnection::isOpen).count();
        return new ExchangeStatus(name(), instruments.size(), historyLoaded.size(), connections.size(), open, lastFrame);
    }

    @PreDestroy
    void stop() {
        connections.forEach(BinanceStreamConnection::stop);
        workers.shutdownNow();
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
