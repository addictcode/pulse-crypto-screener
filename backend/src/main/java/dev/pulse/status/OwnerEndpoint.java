package dev.pulse.status;

import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;

import dev.pulse.market.MarketStore;
import dev.pulse.stream.MarketSocketHandler;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * {@code /actuator/pulse}: how the server copes, for the owner (deploy/stats.sh prints it). Caddy
 * passes only /api and /ws on, so it answers inside the server and nowhere else.
 */
@Component
@Endpoint(id = "pulse")
public class OwnerEndpoint {

    /**
     * @param requests     answered by the API since the start
     * @param serverErrors of them, with a 5xx
     * @param feedAgeMs    since the exchange's newest frame; null before the first
     */
    public record Report(long upMinutes, MarketSocketHandler.Load stream, long requests, long serverErrors,
                         long heapUsedMb, long heapMaxMb, int pairs, Long feedAgeMs) {
    }

    private final MarketSocketHandler sockets;
    private final MarketStore market;
    private final FeedAge feed;
    private final ObjectProvider<MeterRegistry> meters;
    private final long startedAt = System.currentTimeMillis();

    OwnerEndpoint(MarketSocketHandler sockets, MarketStore market, FeedAge feed, ObjectProvider<MeterRegistry> meters) {
        this.sockets = sockets;
        this.market = market;
        this.feed = feed;
        this.meters = meters;
    }

    @ReadOperation
    public Report report() {
        long now = System.currentTimeMillis();
        long requests = 0;
        long errors = 0;
        MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            for (Timer timer : registry.find("http.server.requests").timers()) {
                String uri = timer.getId().getTag("uri");
                // the health check every 30 seconds is not a visitor
                if (uri == null || uri.startsWith("/actuator")) {
                    continue;
                }
                requests += timer.count();
                if ("SERVER_ERROR".equals(timer.getId().getTag("outcome"))) {
                    errors += timer.count();
                }
            }
        }
        Runtime jvm = Runtime.getRuntime();
        return new Report(Duration.ofMillis(now - startedAt).toMinutes(), sockets.load(now), requests, errors,
                (jvm.totalMemory() - jvm.freeMemory()) >> 20, jvm.maxMemory() >> 20, market.symbols().size(), feed.at(now));
    }
}
