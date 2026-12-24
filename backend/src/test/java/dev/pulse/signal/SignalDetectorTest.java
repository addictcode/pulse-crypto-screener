package dev.pulse.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import dev.pulse.config.PulseProperties;
import dev.pulse.depth.DensityScanner;
import dev.pulse.market.MarketStore;
import dev.pulse.market.SymbolMetrics;

/** A signal is announced once it is stored, and a moment without the database does not swallow it. */
class SignalDetectorTest {

    private final MarketStore market = mock(MarketStore.class);
    private final DensityScanner density = mock(DensityScanner.class);
    private final SignalHistory history = mock(SignalHistory.class);
    private final List<Object> announced = new ArrayList<>();

    @Test
    void aSignalThatCouldNotBeStoredFiresOnTheNextScan() {
        market("WIFUSDT");
        when(history.record(any())).thenThrow(new DataAccessResourceFailureException("no database")).thenAnswer(call -> call.getArgument(0));
        SignalDetector detector = detector(false);

        scan(detector);
        assertThat(announced).isEmpty();
        scan(detector);

        assertThat(announced).hasSize(1);
    }

    @Test
    void aFailingListenerDoesNotSilenceTheOtherSignals() {
        market("WIFUSDT", "SOLUSDT");
        when(history.record(any())).thenAnswer(call -> call.getArgument(0));

        scan(detector(true));

        assertThat(announced).hasSize(2);
    }

    private void market(String... symbols) {
        List<SymbolMetrics> rows = new ArrayList<>();
        for (String symbol : symbols) {
            rows.add(pumped(symbol));
        }
        when(market.snapshot(anyLong())).thenReturn(rows);
        when(market.liquidationsBySide(anyString())).thenReturn(new double[2]);
        when(density.latest()).thenReturn(new DensityScanner.DensityState(1, List.of(), Map.of()));
    }

    private SignalDetector detector(boolean failing) {
        return new SignalDetector(market, density, history, event -> {
            announced.add(event);
            if (failing) {
                throw new IllegalStateException("a listener failed");
            }
        }, new PulseProperties(null, null, null, null, new PulseProperties.Signals(true, 2_000, Duration.ZERO, 0, 1.5), null, null, null));
    }

    /** The scheduler logs what a scan throws and runs it again. */
    private static void scan(SignalDetector detector) {
        try {
            detector.scan();
        } catch (RuntimeException e) {
            // the next tick comes anyway
        }
    }

    private static SymbolMetrics pumped(String symbol) {
        return new SymbolMetrics(symbol, 0.8421, 0.1, 5.0, 1.0, 2.0, 9.62, 0.86, 0.77, 1_180_000_000, 1.0, 1.4, 0.01, null, 412_000_000.0, 0.0, 0, null);
    }
}
