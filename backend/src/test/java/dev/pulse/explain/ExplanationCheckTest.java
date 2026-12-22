package dev.pulse.explain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalType;

class ExplanationCheckTest {

    private static final long NOW = 1_790_000_000_000L;
    private static final Signal PUMP = new Signal(7L, SignalType.PUMP, "WIFUSDT", NOW, 1.2345, 3.4, "WIF jumps 3.4% in five minutes",
            "Price 1.2345, +12.0% on the day. Volume 5.1× the hourly pace.").withDirection(1);
    private static final String FACTS = EventFacts.of(PUMP, List.of(), true).forModel();
    private static final String EN = "WIF rose 3.4% in five minutes while trading ran at 5.1 times its hourly pace.";
    private static final String RU = "WIF выросла на 3,4% за пять минут, а торговали ею в 5,1 раза активнее обычного часа.";

    @Test
    void wordsMadeOfTheFactsPass() {
        assertThat(ExplanationCheck.problem(EN, RU, FACTS)).isEmpty();
    }

    @Test
    void aNumberFromNowhereIsRefused() {
        assertThat(ExplanationCheck.problem(EN + " It has 42 million holders.", RU, FACTS)).hasValueSatisfying(p -> assertThat(p).contains("42"));
        assertThat(ExplanationCheck.problem(EN, RU + " Это в 8 раз больше.", FACTS)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {" The price will go higher.", " It is likely to continue.", " You should wait.", " It could recover soon."})
    void anEnglishForecastIsRefused(String tail) {
        assertThat(ExplanationCheck.problem(EN + tail, RU, FACTS)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {" Цена продолжит рост.", " Скорее всего, это надолго.", " Сейчас стоит купить.", " Монета может упасть.", " Вероятно, упадёт."})
    void aRussianForecastIsRefused(String tail) {
        assertThat(ExplanationCheck.problem(EN, RU + tail, FACTS)).isPresent();
    }

    @Test
    void markupAndEmptyAnswersAreRefused() {
        assertThat(ExplanationCheck.problem(EN + " <b>x</b>", RU, FACTS)).contains("markup");
        assertThat(ExplanationCheck.problem("", RU, FACTS)).isPresent();
    }

    @Test
    void theSameNumberWrittenTwoWaysIsTheSame() {
        assertThat(ExplanationCheck.numbers("$1,234.50 and 85,000")).containsExactlyInAnyOrder("1234.5", "85000");
        assertThat(ExplanationCheck.numbers("1 234,5 и 0,450")).containsExactlyInAnyOrder("1234.5", "0.45");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void theRulesExplainEveryKindInBothLanguages(int direction) {
        for (SignalType type : SignalType.values()) {
            Signal s = new Signal(1L, type, "WIFUSDT", NOW, 1.2, 5, "WIF does something", "d").withDirection(direction);
            Explanation e = RuleExplainer.explain(new EventFacts(s, 2, true));
            assertThat(e.ai()).isFalse();
            assertThat(e.en()).startsWith("WIF does something. ").contains("2 times");
            assertThat(e.ru()).contains("WIF").contains("раз: 2").doesNotContain("—");
        }
    }

    @Test
    void aWeekPulseDidNotWatchIsNotSpokenOf() {
        EventFacts young = new EventFacts(PUMP, 0, false);
        assertThat(RuleExplainer.explain(young).ru()).doesNotContain("недел");
        assertThat(RuleExplainer.explain(young).en()).doesNotContain("week");
        assertThat(young.forModel()).doesNotContain("7_days");
        assertThat(RuleExplainer.explain(new EventFacts(PUMP, 0, true)).ru()).contains("За неделю до этого у монеты такого не было");
    }

    @Test
    void onlyTheWeekBeforeTheEventIsCounted() {
        Signal hourAgo = new Signal(1L, SignalType.PUMP, "WIFUSDT", NOW - 3_600_000, 1, 2, "t", "d");
        Signal monthAgo = new Signal(2L, SignalType.PUMP, "WIFUSDT", NOW - 30 * 86_400_000L, 1, 2, "t", "d");
        Signal later = new Signal(3L, SignalType.PUMP, "WIFUSDT", NOW + 1, 1, 2, "t", "d");
        Signal other = new Signal(4L, SignalType.WALL, "WIFUSDT", NOW - 1, 1, 2, "t", "d");

        assertThat(EventFacts.of(PUMP, List.of(PUMP, hourAgo, monthAgo, later, other), true).sameKindWeek()).isEqualTo(1);
    }
}
