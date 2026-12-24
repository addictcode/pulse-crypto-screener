package dev.pulse.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import org.testcontainers.postgresql.PostgreSQLContainer;

import dev.pulse.PulseBackendApplication;
import dev.pulse.TestcontainersConfiguration;
import dev.pulse.account.AccountService;
import dev.pulse.alert.AlertFired;
import dev.pulse.alert.PriceAlert;
import dev.pulse.premium.PremiumService;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalFired;
import dev.pulse.signal.SignalType;

/** What the bot does when the database or Telegram fails for a moment: nothing paid for or promised is lost. */
@SpringBootTest(properties = {
        "pulse.binance.enabled=false",
        "pulse.signals.enabled=false",
        "pulse.telegram.enabled=true",
        "pulse.telegram.token=TEST-TOKEN",
        "pulse.telegram.owner-chat-id=42",
        "pulse.telegram.open=true",
        "pulse.premium.enabled=true",
        "pulse.premium.price-stars=250",
        "pulse.premium.days=30"})
@Import(TestcontainersConfiguration.class)
class BotFailuresIT {

    private static final FakeTelegram telegram = new FakeTelegram();
    private static final AtomicLong signalIds = new AtomicLong();
    private static final DataAccessResourceFailureException NO_DATABASE = new DataAccessResourceFailureException("no database");

    @MockitoSpyBean
    private PremiumService premium;
    @MockitoSpyBean
    private AccountService accounts;
    @Autowired
    private ApplicationEventPublisher events;
    @Autowired
    private PostgreSQLContainer database;
    @Autowired
    private PaymentInbox inbox;

    @DynamicPropertySource
    static void telegramUrl(DynamicPropertyRegistry registry) {
        registry.add("pulse.telegram.api-url", telegram::url);
    }

    @AfterAll
    static void stopFakeTelegram() {
        telegram.close();
    }

    @Test
    void aPaymentThatCouldNotBeRecordedIsTakenAgain() {
        doThrow(NO_DATABASE).doCallRealMethod().when(premium).recordPayment(eq(601L), anyString(), anyInt(), any());

        telegram.payment(601, "charge-601");

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":601") && c.contains("Premium is on until"))).isTrue();
        assertThat(premium.activeUntil(601, Instant.now())).isPresent();
    }

    @Test
    void aStuckPaymentHoldsNobodyAndSurvivesARestart() {
        doThrow(NO_DATABASE).when(premium).recordPayment(eq(602L), anyString(), anyInt(), any());

        telegram.payment(602, "charge-602");
        telegram.message(603, "/help");

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":603") && c.contains("Binance futures"))).as("the next person is answered").isTrue();
        assertThat(FakeTelegram.await(telegram::delivered)).as("Telegram no longer keeps the payment").isTrue();
        assertThat(premium.activeUntil(602, Instant.now())).isEmpty();
        assertThat(telegram.calls).anyMatch(c -> c.contains("\"chat_id\":42") && c.contains("could not be recorded") && c.contains("charge-602"));

        // a second Pulse on the same database, as after a restart: it has only what was written down
        try (ConfigurableApplicationContext restarted = new SpringApplicationBuilder(PulseBackendApplication.class).run(
                "--spring.datasource.url=" + database.getJdbcUrl(), "--spring.datasource.username=" + database.getUsername(),
                "--spring.datasource.password=" + database.getPassword(), "--server.port=0", "--management.server.port=0",
                "--pulse.binance.enabled=false", "--pulse.signals.enabled=false", "--pulse.telegram.enabled=true",
                "--pulse.telegram.token=TEST-TOKEN", "--pulse.telegram.owner-chat-id=42", "--pulse.telegram.open=true",
                "--pulse.telegram.api-url=" + telegram.url(), "--pulse.premium.enabled=true")) {
            assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":602") && c.contains("Premium is on until"))).isTrue();
            assertThat(premium.activeUntil(602, Instant.now())).isPresent();
            assertThat(FakeTelegram.await(() -> inbox.waiting().isEmpty())).isTrue();
        }
    }

    @Test
    void aFailureIsSaidAndNotLeftInSilence() {
        doThrow(NO_DATABASE).when(accounts).known(631);

        telegram.message(631, "/watchlist");

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":631") && c.contains("the fault is mine"))).isTrue();
    }

    @Test
    void signalsKeepComingAfterABlockedChatCouldNotBeUnsubscribed() {
        doThrow(NO_DATABASE).when(accounts).unsubscribe(611);
        accounts.telegramUser(611);
        telegram.refuse(611, 1, "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}");

        fire("the one that breaks");
        assertThat(FakeTelegram.await(() -> telegram.refused.stream().anyMatch(c -> c.contains("\"chat_id\":611")))).isTrue();
        fire("the one after it");

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":42") && c.contains("the one after it"))).isTrue();
    }

    @Test
    void aPriceAlertIsSentAgainWhenTelegramAsksToWait() {
        long user = accounts.telegramUser(621).getId();
        telegram.refuse(621, 1, "{\"ok\":false,\"error_code\":429,\"parameters\":{\"retry_after\":1}}");

        events.publishEvent(new AlertFired(new PriceAlert(1, user, "WIFUSDT", 2.5, true), 2.6));

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":621") && c.contains("WIF"))).isTrue();
    }

    private void fire(String title) {
        events.publishEvent(new SignalFired(new Signal(signalIds.incrementAndGet(), SignalType.PUMP, "WIFUSDT",
                System.currentTimeMillis(), 0.84, 6, title, "Price 0.84.")));
    }
}
