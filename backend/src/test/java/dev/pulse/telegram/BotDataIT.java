package dev.pulse.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import dev.pulse.TestcontainersConfiguration;
import dev.pulse.account.AccountService;
import dev.pulse.account.QuietHours;
import dev.pulse.alert.AlertService;
import dev.pulse.market.Instrument;
import dev.pulse.market.MarketStore;
import dev.pulse.premium.PremiumService;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.SignalType;

/** The person's own data and money in the bot: /forget, refunds, quiet hours, the first message. */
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
class BotDataIT {

    private static final FakeTelegram telegram = new FakeTelegram();

    @Autowired
    private MarketStore market;
    @Autowired
    private AccountService accounts;
    @Autowired
    private AlertService alerts;
    @Autowired
    private PremiumService premium;
    @Autowired
    private SignalHistory history;
    @Autowired
    private JdbcClient jdbc;

    @DynamicPropertySource
    static void telegramUrl(DynamicPropertyRegistry registry) {
        registry.add("pulse.telegram.api-url", telegram::url);
    }

    @AfterAll
    static void stopFakeTelegram() {
        telegram.close();
    }

    @BeforeEach
    void setUp() {
        market.onInstruments(java.util.List.of(new Instrument("WIFUSDT", "WIF", "USDT")));
    }

    @Test
    void forgettingAsksFirstAndThenLeavesOnlyThePayments() {
        long chat = 701;
        premium.recordPayment(chat, "charge-701", 250, Instant.now());
        telegram.message(chat, "/start");
        telegram.message(chat, "/watch WIF");
        assertThat(said(chat, "WIF added to your watchlist")).isTrue();
        long user = accounts.find(chat).orElseThrow().getId();
        alerts.create(user, "WIFUSDT", 9, 1, 50);

        telegram.message(chat, "/forget");
        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":701") && c.contains("watchlist: 1") && c.contains("waiting: 1")
                && c.contains("What stays: records of your payments (1)") && c.contains("forget:yes"))).isTrue();
        assertThat(accounts.known(chat)).as("nothing goes before the button").isTrue();

        telegram.press(chat, "forget:no");
        assertThat(said(chat, "Nothing was deleted")).isTrue();
        assertThat(accounts.known(chat)).isTrue();

        telegram.press(chat, "forget:yes");
        assertThat(said(chat, "Deleted. I no longer know you")).isTrue();
        assertThat(rows("app_user where telegram_chat_id = 701")).isZero();
        for (String table : new String[] {"signal_preference", "watchlist_item", "price_alert"}) {
            assertThat(rows(table + " where user_id = " + user)).as(table).isZero();
        }
        assertThat(alerts.waiting()).as("the price is no longer watched for them").noneMatch(a -> a.userId() == user);
        assertThat(rows("premium_payment where telegram_chat_id = 701")).isEqualTo(1);

        telegram.message(chat, "/forget");
        assertThat(said(chat, "There is nothing to delete")).isTrue();
        assertThat(accounts.known(chat)).as("asking again does not bring the account back").isFalse();
    }

    @Test
    void lookingAroundWithoutStartSubscribesToNothing() {
        telegram.message(702, "/watch WIF");

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":702") && c.contains("WIF added") && c.contains("/start turns them on"))).isTrue();
        assertThat(accounts.telegramRecipients()).noneMatch(r -> r.telegramChatId() == 702);
    }

    @Test
    void theFirstMessageAlreadyShowsTheMarket() {
        history.record(new Signal(null, SignalType.PUMP, "WIFUSDT", System.currentTimeMillis(), 1, 7.5, "WIF jumps 7.5% in five minutes", "d"));

        telegram.message(703, "/start");

        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":703") && c.contains("Latest on the market") && c.contains("WIF jumps 7.5%")
                && c.contains("quiet:ask"))).isTrue();
    }

    @Test
    void aQuietNightTakesTwoPresses() {
        long chat = 704;
        telegram.message(chat, "/start");
        telegram.press(chat, "quiet:ask");
        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":704") && c.contains("What time is it for you now?") && c.contains("quiet:180:23-8"))).isTrue();

        telegram.press(chat, "quiet:180:23-8");
        assertThat(said(chat, "Quiet from 23:00-08:00")).isTrue();
        assertThat(accounts.find(chat).orElseThrow().getQuiet()).isEqualTo(new QuietHours(23, 8, 180));

        telegram.message(chat, "/quiet 22-7");
        assertThat(said(chat, "Quiet from 22:00-07:00")).as("the clock is known by now").isTrue();
        Instant night = Instant.parse("2026-12-24T20:00:00Z");
        assertThat(accounts.receiving(chat, night)).isFalse();
        assertThat(accounts.receiving(chat, night.plusSeconds(12 * 3600))).isTrue();

        telegram.message(chat, "/quiet 25-7");
        assertThat(said(chat, "Two hours from 0 to 23")).isTrue();
        telegram.message(chat, "/quiet off");
        assertThat(said(chat, "Quiet hours are off")).isTrue();
        assertThat(accounts.find(chat).orElseThrow().getQuiet()).isNull();
    }

    @Test
    void aRefundFromTelegramEndsPremiumOnce() {
        long chat = 705;
        telegram.payment(chat, "charge-705");
        assertThat(said(chat, "Premium is on until")).isTrue();

        telegram.refund(chat, "charge-705");
        assertThat(said(chat, "250 Stars are back with you")).isTrue();
        assertThat(premium.active(chat, Instant.now())).isFalse();

        telegram.refund(chat, "charge-705");
        telegram.message(chat, "/quiet nonsense");
        assertThat(said(chat, "Two hours from 0 to 23")).isTrue();
        assertThat(telegram.calls.stream().filter(c -> c.contains("\"chat_id\":705") && c.contains("are back with you"))).hasSize(1);
    }

    @Test
    void onlyTheOwnerRefundsAndOnlyAfterTheButton() {
        long chat = 706;
        premium.recordPayment(chat, "Charge-706", 250, Instant.now());
        long id = premium.payment("Charge-706").orElseThrow().id();

        telegram.message(chat, "/refund Charge-706");
        assertThat(said(chat, "Unknown command")).isTrue();
        telegram.press(chat, "refund:" + id);

        telegram.message(42, "/refund Charge-706");
        assertThat(telegram.awaitCall(c -> c.contains("\"chat_id\":42") && c.contains("Refund this payment?") && c.contains("\"refund:" + id + "\""))).isTrue();
        assertThat(telegram.calls).noneMatch(c -> c.startsWith("refundStarPayment"));

        telegram.refuse(chat, 1, "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: SOMETHING\"}");
        telegram.press(42, "refund:" + id);
        assertThat(said(42, "Telegram did not confirm the refund")).isTrue();
        assertThat(premium.active(chat, Instant.now())).as("no Stars back, premium stays").isTrue();

        telegram.press(42, "refund:" + id);
        assertThat(telegram.awaitCall(c -> c.startsWith("refundStarPayment") && c.contains("\"user_id\":706") && c.contains("Charge-706"))).isTrue();
        assertThat(said(42, "250 Stars went back to chat 706")).isTrue();
        assertThat(premium.active(chat, Instant.now())).isFalse();
        assertThat(telegram.calls.stream().filter(c -> c.startsWith("refundStarPayment"))).hasSize(1);
    }

    private long rows(String from) {
        return jdbc.sql("select count(*) from " + from).query(Long.class).single();
    }

    private static boolean said(long chat, String text) {
        return telegram.awaitCall(c -> c.contains("\"chat_id\":" + chat) && c.contains(text));
    }
}
