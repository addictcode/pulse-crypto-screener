package dev.pulse.ask;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import dev.pulse.depth.DensityScanner;
import dev.pulse.explain.AiProperties;
import dev.pulse.explain.ExplainService;
import dev.pulse.explain.ExplanationCheck;
import dev.pulse.market.MarketStore;
import dev.pulse.market.PositionSide;
import dev.pulse.market.SymbolMetrics;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.status.FeedAge;
import lombok.extern.slf4j.Slf4j;

/**
 * Answers a question about a coin or the market. The rules answer every question at once; when the
 * model is on, the same question asked with {@code ai} gets its text in the model's words, which are
 * shown only if they pass {@link ExplanationCheck}. Questions are never stored or logged.
 */
@Slf4j
@Service
public class AskService {

    static final int EVENTS = 20;
    /** The same question a few minutes later gets the same words: the numbers next to them are fresh anyway. */
    static final long WORDS_TTL_MS = 3 * 60_000;
    private static final int WORDS_KEPT = 500;
    private static final int MAX_WORDS_LENGTH = 900;
    private static final int AT_ONCE = 4;

    /** @param who a name for the limit: the visitor's address or the chat; {@code limit} answers of the model a day */
    public record Asker(String who, int limit) {
    }

    private record Words(long at, List<String> text) {
    }

    private final MarketStore market;
    private final SignalHistory history;
    private final DensityScanner density;
    private final ExplainService explain;
    private final FeedAge feed;
    private final AskLimits limits;
    private final AnswerWriter writer;
    private final AiProperties config;
    private final Clock clock;
    private final Semaphore slots = new Semaphore(AT_ONCE);
    private final Map<String, Words> words = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Words> eldest) {
            return size() > WORDS_KEPT;
        }
    };

    @Autowired
    AskService(MarketStore market, SignalHistory history, DensityScanner density, ExplainService explain, FeedAge feed, AskLimits limits,
               ObjectProvider<AnswerWriter> writer, AiProperties config) {
        this(market, history, density, explain, feed, limits, writer.getIfAvailable(), config, Clock.systemUTC());
    }

    AskService(MarketStore market, SignalHistory history, DensityScanner density, ExplainService explain, FeedAge feed, AskLimits limits,
               AnswerWriter writer, AiProperties config, Clock clock) {
        this.market = market;
        this.history = history;
        this.density = density;
        this.explain = explain;
        this.feed = feed;
        this.limits = limits;
        this.writer = writer;
        this.config = config;
        this.clock = clock;
    }

    /**
     * @param about the pair the conversation is about, or null
     * @param ai    whether to wait for the model's words; without it the answer is instant and
     *              {@link Answer#canAi} tells whether asking again would give more
     */
    public Answer ask(String text, String about, boolean ru, Asker asker, boolean ai) {
        long now = clock.millis();
        Question question = QuestionParser.parse(text, about, market::isListed);
        RuleAnswers rules = new RuleAnswers(ru);
        SymbolMetrics row = question.symbol() == null ? null : market.metrics(question.symbol(), now).orElse(null);
        if (row == null) {
            // a listed pair without a price yet is answered like a coin Pulse does not have
            Question asked = question.symbol() == null ? question
                    : new Question(question.text(), Topic.UNKNOWN, null, dev.pulse.signal.Text.base(question.symbol()), null);
            return rules.market(asked, market.snapshot(now), market.liquidatedSince(now - CoinFacts.DAY_MS), market.liveness().orElse(null)).offering(false, left(asker));
        }
        CoinFacts facts = facts(row, now);
        Answer answer = rules.coin(question, facts);
        if (writer == null || !question.topic().ai || stale(now)) {
            return answer.offering(false, left(asker));
        }
        String key = question.symbol() + "/" + ru + "/" + question.text().toLowerCase(Locale.ROOT);
        List<String> known = remembered(key, now);
        if (known != null) {
            return answer.worded(known, left(asker));
        }
        if (!ai) {
            return answer.offering(left(asker) > 0, left(asker));
        }
        return written(question, facts, ru, asker)
                .map(text2 -> {
                    remember(key, text2, now);
                    return answer.worded(text2, left(asker));
                })
                .orElseGet(() -> answer.offering(false, left(asker)));
    }

    private CoinFacts facts(SymbolMetrics row, long now) {
        List<Signal> signals = history.recentFor(row.symbol(), EVENTS);
        Signal latest = CoinFacts.latest(signals, now);
        double[] liquidated = market.liquidationsBySide(row.symbol());
        return new CoinFacts(row, signals, latest == null ? null : explain.explain(latest, false), density.walls(row.symbol()),
                liquidated[PositionSide.LONG.ordinal()], liquidated[PositionSide.SHORT.ordinal()], now);
    }

    private Optional<List<String>> written(Question question, CoinFacts facts, boolean ru, Asker asker) {
        Instant now = clock.instant();
        if (left(asker) <= 0 || !slots.tryAcquire()) {
            return Optional.empty();
        }
        try {
            if (!allowed(asker, now)) {
                return Optional.empty();
            }
            String given = facts.forModel();
            Optional<String> text = writer.answer(question.text(), given, ru);
            Optional<String> problem = text.flatMap(t -> ExplanationCheck.problem(t, given, MAX_WORDS_LENGTH));
            if (problem.isPresent()) {
                log.warn("AI answers: refused, {}", problem.get());
                return Optional.empty();
            }
            return text.map(t -> t.lines().map(String::strip).filter(l -> !l.isEmpty()).toList());
        } catch (RuntimeException e) {
            // no key, no network, an overloaded API: the person has the rules' answer all the same
            log.warn("AI answers: request failed: {}", e.toString());
            return Optional.empty();
        } finally {
            slots.release();
        }
    }

    /** Takes the question from both budgets, or from neither. */
    private boolean allowed(Asker asker, Instant now) {
        if (!limits.take(asker.who(), asker.limit(), now)) {
            return false;
        }
        boolean allowed = false;
        try {
            allowed = limits.takeFromAll(config.questions(), now);
        } finally {
            if (!allowed) {
                limits.giveBack(asker.who(), now);
            }
        }
        return allowed;
    }

    /** Old numbers must not be told as news. */
    private boolean stale(long now) {
        Long age = feed.at(now);
        return age != null && age > FeedAge.STALE_MS;
    }

    private Integer left(Asker asker) {
        return writer == null ? null : limits.left(asker.who(), asker.limit(), clock.instant());
    }

    private List<String> remembered(String key, long now) {
        synchronized (words) {
            Words known = words.get(key);
            return known == null || now - known.at() > WORDS_TTL_MS ? null : known.text();
        }
    }

    private void remember(String key, List<String> text, long now) {
        synchronized (words) {
            words.remove(key);
            words.put(key, new Words(now, text));
        }
    }
}
