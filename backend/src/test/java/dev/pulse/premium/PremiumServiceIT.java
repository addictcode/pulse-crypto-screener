package dev.pulse.premium;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import dev.pulse.TestcontainersConfiguration;

@SpringBootTest(properties = {"pulse.binance.enabled=false", "pulse.signals.enabled=false",
        "pulse.premium.enabled=true", "pulse.premium.price-stars=250", "pulse.premium.days=30"})
@Import(TestcontainersConfiguration.class)
class PremiumServiceIT {

    private static final Instant NOW = Instant.parse("2026-11-01T12:00:00Z");

    @Autowired
    private PremiumService premium;

    @Test
    void aPaymentBuysThirtyDaysAndAnEarlyOneAddsToThem() {
        long chat = 9_001;
        assertThat(premium.active(chat, NOW)).isFalse();

        Instant first = premium.recordPayment(chat, "charge-a", 250, NOW);
        assertThat(first).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(premium.active(chat, NOW.plus(Duration.ofDays(29)))).isTrue();
        assertThat(premium.active(chat, NOW.plus(Duration.ofDays(31)))).isFalse();

        Instant second = premium.recordPayment(chat, "charge-b", 250, NOW.plus(Duration.ofDays(10)));
        assertThat(second).as("paid before the end: added on top").isEqualTo(NOW.plus(Duration.ofDays(60)));
    }

    @Test
    void theSameChargeTwiceIsOnePayment() {
        long chat = 9_002;
        Instant until = premium.recordPayment(chat, "charge-c", 250, NOW);

        assertThat(premium.recordPayment(chat, "charge-c", 250, NOW.plus(Duration.ofDays(1)))).isEqualTo(until);
        assertThat(premium.activeUntil(chat, NOW)).contains(until);
    }

    @Test
    void aPaymentAfterTheEndStartsAFreshPeriod() {
        long chat = 9_003;
        premium.recordPayment(chat, "charge-d", 250, NOW);
        Instant later = NOW.plus(Duration.ofDays(45));

        assertThat(premium.recordPayment(chat, "charge-e", 250, later)).isEqualTo(later.plus(Duration.ofDays(30)));
    }

    @Test
    void onlyOurInvoiceAtTodaysPriceInStarsIsAccepted() {
        assertThat(premium.acceptable(PremiumProperties.PAYLOAD, "XTR", 250)).isTrue();
        assertThat(premium.acceptable(PremiumProperties.PAYLOAD, "XTR", 100)).as("an old price").isFalse();
        assertThat(premium.acceptable(PremiumProperties.PAYLOAD, "USD", 250)).isFalse();
        assertThat(premium.acceptable("something-else", "XTR", 250)).isFalse();
    }

    @Test
    void aLongChargeIdIsRecorded() {
        // Telegram does not promise a length, and a payment must not fail over it
        String charge = "stx" + "A".repeat(300);

        premium.recordPayment(9_004, charge, 250, NOW);

        assertThat(premium.active(9_004, NOW)).isTrue();
    }

    @Test
    void aRefundTakesAwayTheDaysOfThatPaymentOnly() {
        long chat = 9_010;
        premium.recordPayment(chat, "r-1", 250, NOW);
        premium.recordPayment(chat, "r-2", 250, NOW.plus(Duration.ofDays(10)));
        premium.recordPayment(chat, "r-3", 250, NOW.plus(Duration.ofDays(20)));

        assertThat(premium.refund(chat, "r-2", 250, NOW.plus(Duration.ofDays(21)))).isTrue();
        assertThat(premium.activeUntil(chat, NOW)).as("two of three periods are left").contains(NOW.plus(Duration.ofDays(60)));

        assertThat(premium.refund(chat, "r-2", 250, NOW.plus(Duration.ofDays(22)))).as("told twice").isFalse();
        assertThat(premium.activeUntil(chat, NOW)).contains(NOW.plus(Duration.ofDays(60)));
        assertThat(premium.recordPayment(chat, "r-2", 250, NOW.plus(Duration.ofDays(23)))).isNotNull();
        assertThat(premium.activeUntil(chat, NOW)).as("the old payment delivered again").contains(NOW.plus(Duration.ofDays(60)));

        premium.refund(chat, "r-1", 250, NOW.plus(Duration.ofDays(24)));
        assertThat(premium.activeUntil(chat, NOW)).as("the last one counts from its own day").contains(NOW.plus(Duration.ofDays(50)));
        premium.refund(chat, "r-3", 250, NOW.plus(Duration.ofDays(25)));
        assertThat(premium.active(chat, NOW)).isFalse();
        assertThat(premium.paymentsOf(chat)).as("the records stay").isEqualTo(3);
    }

    @Test
    void aRefundThatComesBeforeItsPaymentWins() {
        long chat = 9_011;
        assertThat(premium.refund(chat, "early", 250, NOW)).isTrue();
        premium.recordPayment(chat, "early", 250, NOW.plusSeconds(5));

        assertThat(premium.active(chat, NOW.plusSeconds(6))).isFalse();
    }
}
