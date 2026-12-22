package dev.pulse.api;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;
import dev.pulse.explain.ExplainService;
import dev.pulse.explain.Explanation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.pulse.signal.OutcomeStats;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalAuditLog;
import dev.pulse.signal.SignalHistory;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/signals")
@RequiredArgsConstructor
public class SignalController {

    private final SignalHistory history;
    private final SignalAuditLog audits;
    private final ExplainService explain;

    /** Newest first; with a symbol, that pair's history from the database. */
    @GetMapping
    public List<Signal> signals(@RequestParam(required = false) String symbol,
                                @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return symbol == null ? history.recent(limit) : history.recentFor(symbol, limit);
    }

    /** One event in plain words; 404 for a signal that does not exist. */
    @GetMapping("/{id}/explain")
    public Explanation explain(@PathVariable long id) {
        return explain.explain(id, true).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** How each kind of signal played out over the last {@code days} days. */
    @GetMapping("/stats")
    public List<OutcomeStats> stats(@RequestParam(defaultValue = "7") @Min(1) @Max(90) int days) {
        return history.outcomes(Instant.now().minus(Duration.ofDays(days)));
    }

    /** How many signals the nightly check found in the exchange's candles over the last {@code days} days. */
    @GetMapping("/audit")
    public SignalAuditLog.Totals audit(@RequestParam(defaultValue = "7") @Min(1) @Max(90) int days) {
        return audits.since(Instant.now().minus(Duration.ofDays(days)), days);
    }
}
