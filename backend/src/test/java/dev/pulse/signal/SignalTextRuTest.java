package dev.pulse.signal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SignalTextRuTest {

    private static Signal signal(SignalType type, double value, int direction) {
        return new Signal(1L, type, "WIFUSDT", 0, 1, value, "title", "detail", direction, null, null, null);
    }

    @Test
    void moneyIsWrittenTheRussianWay() {
        assertThat(Text.usd(7_300_000, true)).isEqualTo("$7,3 млн");
        assertThat(Text.usd(1_180_000_000, true)).isEqualTo("$1,18 млрд");
        assertThat(Text.usd(650_000, true)).isEqualTo("$650 тыс.");
        assertThat(Text.usd(420, true)).isEqualTo("$420");
        assertThat(Text.usd(999_700, true)).as("not a thousand thousand").isEqualTo("$1,0 млн");
        assertThat(Text.usd(999_960_000, true)).isEqualTo("$1,00 млрд");
        assertThat(Text.usd(7_300_000, false)).isEqualTo("$7.3M");
        assertThat(Text.pct(-4.2, 1, true)).isEqualTo("−4,2%");
    }

    @Test
    void saysWhatTheSiteSays() {
        assertThat(SignalTextRu.title(signal(SignalType.PUMP, 2.84, 1))).isEqualTo("WIF растёт на 2,8% за 5 минут");
        assertThat(SignalTextRu.title(signal(SignalType.DUMP, 3.1, -1))).isEqualTo("WIF падает на 3,1% за 5 минут");
        assertThat(SignalTextRu.title(signal(SignalType.VOLUME, 4.25, 1))).isEqualTo("WIF: объём в 4,3× выше часового темпа");
        assertThat(SignalTextRu.title(signal(SignalType.OPEN_INTEREST, 5, -1))).isEqualTo("Открытый интерес WIF упал на 5,0% за 15 минут");
        assertThat(SignalTextRu.title(signal(SignalType.FUNDING, 0.12, 1))).isEqualTo("WIF: фандинг +0,120%, лонги платят шортам");
        assertThat(SignalTextRu.title(signal(SignalType.LIQUIDATIONS, 1_200_000, -1))).isEqualTo("WIF: $1,2 млн лонгов ликвидировано за 5 минут");
        assertThat(SignalTextRu.title(signal(SignalType.WALL, 0.25, 1))).isEqualTo("WIF в 0,25% над стеной на покупку");
    }
}
