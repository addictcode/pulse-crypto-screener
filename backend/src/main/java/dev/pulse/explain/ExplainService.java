package dev.pulse.explain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import lombok.extern.slf4j.Slf4j;

/**
 * Explains an event in plain words. The rules always have an answer; the model's is used when it is
 * switched on, passed {@link ExplanationCheck} and fits the daily limit. One event is asked about
 * once, however many people look at it: the first request asks, the others wait for the same answer.
 */
@Slf4j
@Service
public class ExplainService {

    private static final int HISTORY = 100;
    private static final int AT_ONCE = 3;

    private final SignalHistory history;
    private final ExplanationStore store;
    private final EventWriter writer;
    private final AiProperties config;
    private final Clock clock;
    private final Map<Long, CompletableFuture<Explanation>> asking = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(AT_ONCE);
    private LocalDate day;
    private int askedToday;

    @Autowired
    ExplainService(SignalHistory history, ExplanationStore store, ObjectProvider<EventWriter> writer, AiProperties config) {
        this(history, store, writer.getIfAvailable(), config, Clock.systemUTC());
    }

    ExplainService(SignalHistory history, ExplanationStore store, EventWriter writer, AiProperties config, Clock clock) {
        this.history = history;
        this.store = store;
        this.writer = writer;
        this.config = config;
        this.clock = clock;
    }

    public boolean aiEnabled() {
        return writer != null;
    }

    /** @return empty for a signal that does not exist */
    public Optional<Explanation> explain(long signalId, boolean allowAi) {
        return history.byId(signalId).map(s -> explain(s, allowAi));
    }

    public Explanation explain(Signal signal, boolean allowAi) {
        EventFacts facts = EventFacts.of(signal, history.recentFor(signal.symbol(), HISTORY),
                history.watchedEveryDay(Instant.ofEpochMilli(signal.time()), 7));
        Explanation rules = RuleExplainer.explain(facts);
        if (!allowAi || writer == null) {
            return rules;
        }
        Optional<ExplanationStore.Row> known = store.find(signal.id());
        if (known.isPresent()) {
            return ai(known.get().words(), rules);
        }
        if (signal.time() < clock.millis() - config.maxAge().toMillis()) {
            return rules;
        }
        CompletableFuture<Explanation> mine = new CompletableFuture<>();
        CompletableFuture<Explanation> running = asking.putIfAbsent(signal.id(), mine);
        if (running != null) {
            return running.join();
        }
        try {
            mine.complete(ask(signal, facts, rules));
        } finally {
            // also after an error: whoever waits gets the rules instead of waiting forever
            mine.complete(rules);
            asking.remove(signal.id());
        }
        return mine.join();
    }

    private Explanation ask(Signal signal, EventFacts facts, Explanation rules) {
        // answered between the look into the table and taking the turn
        Optional<ExplanationStore.Row> known = store.find(signal.id());
        if (known.isPresent()) {
            return ai(known.get().words(), rules);
        }
        if (!slots.tryAcquire()) {
            return rules;
        }
        try {
            Instant now = clock.instant();
            if (!withinDailyLimit(now)) {
                return rules;
            }
            String given = facts.forModel();
            EventWriter.Words words = writer.write(given).orElse(null);
            if (words != null) {
                Optional<String> problem = ExplanationCheck.problem(words.en(), words.ru(), given);
                if (problem.isPresent()) {
                    log.warn("AI explanations: signal {} refused, {}", signal.id(), problem.get());
                    words = null;
                }
            }
            store.save(signal.id(), words, config.model(), now);
            return ai(words, rules);
        } catch (RuntimeException e) {
            // no key, no network, an overloaded API: the page has its explanation all the same
            log.warn("AI explanations: request failed: {}", e.toString());
            return rules;
        } finally {
            slots.release();
        }
    }

    /** Failed requests count too: an outage must not turn into a storm of retries. */
    private synchronized boolean withinDailyLimit(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        if (!today.equals(day)) {
            askedToday = store.askedSince(today.atStartOfDay(ZoneOffset.UTC).toInstant());
            day = today;
        }
        if (askedToday >= config.dailyLimit()) {
            return false;
        }
        askedToday++;
        return true;
    }

    private static Explanation ai(EventWriter.Words words, Explanation rules) {
        return words == null ? rules : new Explanation(words.en(), words.ru(), true);
    }
}
