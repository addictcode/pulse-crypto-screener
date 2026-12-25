package dev.pulse.ask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class QuestionParserTest {

    private static final Set<String> LISTED = Set.of("BTCUSDT", "ETHUSDT", "SOLUSDT", "INITUSDT", "TONUSDT", "ONEUSDT", "NEARUSDT", "MEUSDT", "NOTUSDT",
            "1000PEPEUSDT", "XRPUSDT", "THEUSDT", "SUSDT", "HOTUSDT", "UPUSDT");

    private static Question parse(String text) {
        return QuestionParser.parse(text, null, LISTED::contains);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "What's up with INIT? | INITUSDT | OVERVIEW",
            "what's up with init | INITUSDT | OVERVIEW",
            "что с битком? | BTCUSDT | OVERVIEW",
            "Что происходит с эфиром | ETHUSDT | OVERVIEW",
            "что там по тону | | OVERVIEW",
            "как там TON | TONUSDT | OVERVIEW",
            "что с near | NEARUSDT | OVERVIEW",
            "is the $ONE ok | ONEUSDT | OVERVIEW",
            "SOLUSDT | SOLUSDT | OVERVIEW",
            "btc | BTCUSDT | OVERVIEW",
            "Is SOL falling? | SOLUSDT | OVERVIEW",
            "Почему падает солана? | SOLUSDT | WHY",
            "why is pepe pumping | 1000PEPEUSDT | WHY",
            "Кого ликвидировало в ETH? | ETHUSDT | LIQUIDATIONS",
            "какой фандинг у XRP | XRPUSDT | FUNDING",
            "open interest of SOL | SOLUSDT | OPEN_INTEREST",
            "объём BTC | BTCUSDT | VOLUME",
            "Will BTC go up? | BTCUSDT | FORECAST",
            "стоит ли покупать INIT | INITUSDT | FORECAST",
            "что будет с битком завтра | BTCUSDT | FORECAST",
            "Where is the support for BTC | BTCUSDT | LEVELS",
            "крупные заявки по ETH | ETHUSDT | LEVELS",
            "Что обычно бывает после пампа? | | AFTER",
            "What usually happens after a pump? | | AFTER",
            "Что сейчас растёт? | | GAINERS",
            "Что сейчас оживает? | | WAKING",
            "какие монеты проснулись | | WAKING",
            "What is waking up right now? | | WAKING",
            "Насколько оживился SOL? | SOLUSDT | WAKING",
            "что упало | | LOSERS",
            "What is rising right now? | | GAINERS",
            "What is happening on the market? | | OVERVIEW",
            "Почему падает рынок? | | WHY",
            "Где сейчас объём? | | VOLUME",
            "write me a poem | | UNKNOWN",
            "привет | | UNKNOWN",
    })
    void findsTheCoinAndTheTopic(String text, String symbol, Topic topic) {
        Question q = parse(text);
        assertThat(q.symbol()).as(text).isEqualTo(symbol);
        assertThat(q.topic()).as(text).isEqualTo(topic);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "сообщи, если BTC упадёт ниже 85 000 | 85000 | false | -1",
            "tell me when BTC is above 85,000 | 85000 | false | 1",
            "напиши когда биток будет выше 100к | 100000 | false | 1",
            "alert BTC 85000.5 | 85000.5 | false | 0",
            "сообщи, если 1000PEPE упадёт до 0,0123 | 0.0123 | false | -1",
            "notify me if ETH drops 5% | 5 | true | -1",
            "дай знать, если ETH вырастет на 7,5 процентов | 7.5 | true | 1",
    })
    void readsThePriceOfAnAlert(String text, double value, boolean percent, int direction) {
        Question q = parse(text);
        assertThat(q.topic()).isEqualTo(Topic.ALERT);
        assertThat(q.level()).as(text).isEqualTo(new Question.Level(value, percent, direction));
    }

    @Test
    void anAlertWithoutAUsablePriceSaysSo() {
        assertThat(parse("сообщи про BTC").level()).isNull();
        // five percent which way?
        assertThat(parse("alert BTC 5%").level()).isNull();
        assertThat(parse("tell me when BTC falls 100%").level()).isNull();
    }

    @Test
    void theConversationKeepsItsCoinUntilTheMarketOrAnotherCoinIsNamed() {
        assertThat(QuestionParser.parse("а почему?", "INITUSDT", LISTED::contains).symbol()).isEqualTo("INITUSDT");
        assertThat(QuestionParser.parse("а ETH?", "INITUSDT", LISTED::contains).symbol()).isEqualTo("ETHUSDT");
        assertThat(QuestionParser.parse("что с рынком?", "INITUSDT", LISTED::contains).symbol()).isNull();
        assertThat(QuestionParser.parse("why?", "GONEUSDT", LISTED::contains).symbol()).isNull();
    }

    @Test
    void aCoinBinanceDoesNotHaveIsNamedInTheAnswer() {
        assertThat(parse("что с FOOBAR?").missing()).isEqualTo("FOOBAR");
        assertThat(parse("what about $nope").missing()).isEqualTo("NOPE");
    }

    @Test
    void markupAndLengthAreCut() {
        assertThat(parse("что с <b>BTC</b>\n{{x}}").text()).doesNotContain("<", "{", "\n");
        assertThat(parse("BTC ".repeat(200)).text()).hasSizeLessThanOrEqualTo(QuestionParser.MAX_LENGTH);
    }
}
