package dev.pulse.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import dev.pulse.TestcontainersConfiguration;
import dev.pulse.account.AccountService;
import dev.pulse.market.Candle;
import dev.pulse.market.Instrument;
import dev.pulse.market.MarketStore;

@SpringBootTest(properties = {"pulse.binance.enabled=false", "pulse.signals.enabled=false"})
@Import(TestcontainersConfiguration.class)
class AlertWatcherIT {

    @Autowired
    private AlertService alerts;
    @Autowired
    private AccountService accounts;
    @Autowired
    private MarketStore market;

    @Autowired
    private TransactionTemplate transactions;

    private final List<Object> published = new ArrayList<>();
    private AlertWatcher watcher;
    private long userId;

    @BeforeEach
    void setUp() {
        market.onInstruments(List.of(new Instrument("ALRTUSDT", "ALRT", "USDT")));
        price(2.0);
        watcher = new AlertWatcher(alerts, market, published::add);
        userId = accounts.telegramUser(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)).getId();
    }

    @Test
    void firesOnceWhenThePriceGetsThere() {
        PriceAlert up = alerts.create(userId, "ALRTUSDT", 2.5, 2.0, 50);
        PriceAlert down = alerts.create(userId, "ALRTUSDT", 1.5, 2.0, 50);
        assertThat(up.above()).isTrue();
        assertThat(down.above()).isFalse();

        watcher.check();
        assertThat(published).isEmpty();

        price(2.6);
        watcher.check();
        watcher.check();

        assertThat(published).containsExactly(new AlertFired(up, 2.6));
        assertThat(alerts.waitingFor(userId)).containsExactly(down);
    }

    @Test
    void refusesAlertsThatMakeNoSense() {
        alerts.create(userId, "ALRTUSDT", 3.0, 2.0, 50);

        assertThatThrownBy(() -> alerts.create(userId, "ALRTUSDT", 3.0, 2.0, 50)).hasMessageContaining("already an alert");
        assertThatThrownBy(() -> alerts.create(userId, "ALRTUSDT", 2.0, 2.0, 50)).hasMessageContaining("current price");
        assertThatThrownBy(() -> alerts.create(userId, "ALRTUSDT", -1, 2.0, 50)).hasMessageContaining("positive");
    }

    @Test
    void oneUserCannotRemoveAnothersAlert() {
        PriceAlert mine = alerts.create(userId, "ALRTUSDT", 4.0, 2.0, 50);
        long stranger = accounts.telegramUser(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)).getId();

        assertThat(alerts.remove(stranger, mine.id())).isFalse();
        assertThat(alerts.remove(userId, mine.id())).isTrue();
        assertThat(alerts.waiting()).doesNotContain(mine);
    }

    @Test
    void anAlertSetWhileAnotherIsBeingSavedIsWatchedToo() {
        List<PriceAlert> created = new ArrayList<>();
        transactions.executeWithoutResult(outer -> {
            created.add(alerts.create(userId, "ALRTUSDT", 5.0, 2.0, 50));
            // somebody else's alert starts and commits before ours does
            CompletableFuture.runAsync(() -> created.add(alerts.create(userId, "ALRTUSDT", 6.0, 2.0, 50))).join();
        });

        assertThat(alerts.waiting()).containsAll(created);
    }

    @Test
    void anAlertThatWasNotSavedIsNotWatched() {
        List<PriceAlert> created = new ArrayList<>();
        transactions.executeWithoutResult(status -> {
            created.add(alerts.create(userId, "ALRTUSDT", 7.0, 2.0, 50));
            status.setRollbackOnly();
        });

        assertThat(alerts.waiting()).doesNotContainAnyElementsOf(created);
    }

    @Test
    void twoChecksAtOnceAnnounceAnAlertOnce() throws Exception {
        // the real market stays at 2.0, or the application's own watcher may take the alert first
        alerts.create(userId, "ALRTUSDT", 2.5, 2.0, 50);
        List<Object> announced = new CopyOnWriteArrayList<>();
        // the second check starts while the first one is between reading the list and marking the alert
        CountDownLatch bothReading = new CountDownLatch(2);
        MarketStore slow = mock(MarketStore.class);
        when(slow.price("ALRTUSDT")).thenAnswer(call -> {
            bothReading.countDown();
            bothReading.await(1, TimeUnit.SECONDS);
            return 2.6;
        });
        AlertWatcher shared = new AlertWatcher(alerts, slow, announced::add);

        CompletableFuture<Void> first = CompletableFuture.runAsync(shared::check);
        CompletableFuture<Void> second = CompletableFuture.runAsync(shared::check);
        CompletableFuture.allOf(first, second).get(20, TimeUnit.SECONDS);

        assertThat(announced).hasSize(1);
    }

    @Test
    void aFailingListenerDoesNotSilenceTheOtherAlerts() {
        alerts.create(userId, "ALRTUSDT", 2.4, 2.0, 50);
        alerts.create(userId, "ALRTUSDT", 2.5, 2.0, 50);
        price(2.6);
        List<Object> announced = new ArrayList<>();

        new AlertWatcher(alerts, market, event -> {
            announced.add(event);
            throw new IllegalStateException("a listener failed");
        }).check();

        assertThat(announced).hasSize(2);
    }

    private void price(double value) {
        market.onCandle("ALRTUSDT", new Candle(System.currentTimeMillis(), value, value, value, value, 1, false));
    }
}
