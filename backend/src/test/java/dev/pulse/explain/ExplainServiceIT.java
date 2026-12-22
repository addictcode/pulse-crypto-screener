package dev.pulse.explain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.pulse.TestcontainersConfiguration;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.SignalType;

/** The model's words: asked for once, kept, limited by the day, and never in the way of an answer. */
@SpringBootTest(properties = {"pulse.binance.enabled=false", "pulse.signals.enabled=false"})
@Import(TestcontainersConfiguration.class)
class ExplainServiceIT {

    private static final EventWriter.Words GOOD = new EventWriter.Words(
            "WIF rose 3.4% in five minutes, which is a sharp move for such a short time.",
            "WIF выросла на 3,4% за пять минут, для такого короткого времени это резкое движение.");

    @Autowired
    private SignalHistory history;
    @Autowired
    private ExplanationStore store;
    @Autowired
    private ExplainService configured;
    @Autowired
    private JdbcClient jdbc;

    private final AtomicInteger requests = new AtomicInteger();
    private Supplier<Optional<EventWriter.Words>> answer = () -> Optional.of(GOOD);

    @BeforeEach
    void clean() {
        jdbc.sql("delete from signal_explanation").update();
    }

    private ExplainService service(int limit) {
        EventWriter writer = facts -> {
            requests.incrementAndGet();
            return answer.get();
        };
        return new ExplainService(history, store, writer,
                new AiProperties(true, "test-model", limit, 10, Duration.ofHours(24), Duration.ofSeconds(5)), Clock.fixed(Instant.now(), ZoneOffset.UTC));
    }

    private Signal event(Duration ago) {
        return history.record(new Signal(null, SignalType.PUMP, "WIFUSDT", System.currentTimeMillis() - ago.toMillis(), 1.2, 3.4,
                "WIF jumps 3.4% in five minutes", "Price 1.2000."));
    }

    @Test
    void aWeekIsWatchedOnlyWithASignalOnEachOfItsDays() {
        jdbc.sql("delete from signal").update();
        Instant now = Instant.now();
        for (int day = 0; day < 7; day++) {
            assertThat(history.watchedEveryDay(now, 7)).isFalse();
            event(Duration.ofHours(day * 24L + 12));
        }
        assertThat(history.watchedEveryDay(now, 7)).isTrue();
    }

    @Test
    void offByDefaultAndStillExplains() {
        assertThat(configured.aiEnabled()).isFalse();
        assertThat(configured.explain(event(Duration.ZERO), true).ai()).isFalse();
        assertThat(configured.explain(-1, true)).isEmpty();
    }

    @Test
    void oneEventIsAskedAboutOnceEvenAfterARestart() {
        Signal event = event(Duration.ZERO);
        assertThat(service(10).explain(event, true)).isEqualTo(new Explanation(GOOD.en(), GOOD.ru(), true));
        assertThat(service(10).explain(event, true).ai()).isTrue();
        assertThat(requests).hasValue(1);
    }

    @Test
    void aCrowdOnOneEventMakesOneRequest() {
        Signal event = event(Duration.ZERO);
        answer = () -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Optional.of(GOOD);
        };
        ExplainService service = service(10);
        List<CompletableFuture<Explanation>> crowd = IntStream.range(0, 12)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> service.explain(event, true), Thread::startVirtualThread)).toList();

        assertThat(crowd).allSatisfy(c -> assertThat(c.join().ai()).isTrue());
        assertThat(requests).hasValue(1);
    }

    @Test
    void theDailyLimitSurvivesARestart() {
        assertThat(service(1).explain(event(Duration.ZERO), true).ai()).isTrue();
        assertThat(service(1).explain(event(Duration.ZERO), true).ai()).isFalse();
        assertThat(requests).hasValue(1);
    }

    @Test
    void aBadAnswerIsNotShownAndNotAskedForAgain() {
        answer = () -> Optional.of(new EventWriter.Words(GOOD.en() + " It will keep rising.", GOOD.ru()));
        Signal event = event(Duration.ZERO);
        assertThat(service(10).explain(event, true).ai()).isFalse();
        assertThat(service(10).explain(event, true).ai()).isFalse();
        assertThat(requests).hasValue(1);
    }

    @Test
    void anOutageLeavesTheRulesAndMayBeTriedLater() {
        answer = () -> {
            throw new IllegalStateException("no network");
        };
        Signal event = event(Duration.ZERO);
        ExplainService service = service(10);
        assertThat(service.explain(event, true).ai()).isFalse();
        answer = () -> Optional.of(GOOD);
        assertThat(service.explain(event, true).ai()).isTrue();
    }

    @Test
    void oldEventsAndPeopleWithoutPremiumCostNothing() {
        service(10).explain(event(Duration.ofHours(30)), true);
        service(10).explain(event(Duration.ZERO), false);
        assertThat(requests).hasValue(0);
    }
}
