package dev.pulse.telegram;

import java.time.Instant;
import java.util.List;

import dev.pulse.depth.DensityScanner;
import dev.pulse.market.MarketStore;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import lombok.RequiredArgsConstructor;

/** The last 24 hours in one message, for /digest and for the channel. */
@RequiredArgsConstructor
final class BotDigest {

    private final SignalHistory history;
    private final MarketStore market;
    private final DensityScanner density;

    /** The digest as of now: the last 24 hours of signals and liquidations, the walls standing now. */
    String text(boolean ru) {
        long now = System.currentTimeMillis();
        List<Signal> moves = DailyDigest.sharpest(history.since(Instant.ofEpochMilli(now - DailyDigest.DAY_MS)), now, DailyDigest.MOVES);
        return DailyDigest.format(moves, market.liquidatedSince(now - DailyDigest.DAY_MS),
                DailyDigest.largest(density.latest().walls(), DailyDigest.WALLS), now, ru);
    }
}
