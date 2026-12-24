package dev.pulse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * No text of the server promises where the price goes. Reads the string literals of the source, so
 * a new sentence is checked without anyone remembering to add it here. The site's dictionaries have
 * the same check in web/src/honest-words.test.ts.
 */
class HonestWordsTest {

    private static final Path SOURCE = Path.of("src/main/java/dev/pulse");
    /** They hold the forbidden words themselves: what people ask, what the model may not say and is told not to. */
    private static final List<String> LISTS = List.of("QuestionParser.java", "ExplanationCheck.java", "ClaudeWriter.java", "ClaudeAnswerWriter.java");
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    static final Pattern PROMISE = Pattern.compile(
            "\\b(will (rise|fall|grow|drop|pump|dump|go (up|down)|continue)|going to (rise|fall|pump|dump)|guarantee\\w*|profit\\w*|(buy|sell) now|sure thing|can't lose|expected to|likely to)\\b"
                    + "|выраст(ет|ут)|упад(ёт|ет|ут)|пойд(ёт|ет) (вверх|вниз|выше|ниже)|будет (расти|падать)|продолжит|гарант|прибыл|заработа(ешь|ть|й)|покупай|продавай|скорее всего",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Questions and commands a person says, and refusals to guess. */
    private static final Pattern ALLOWED = Pattern.compile("^Вырастет ли |упадёт на 5%|^Will .*\\?$|^Сообщи, если ");

    @Test
    void noTextPromisesWhereThePriceGoes() throws Exception {
        List<String> found = new ArrayList<>();
        int read = 0;
        try (Stream<Path> files = Files.walk(SOURCE)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java") && !LISTS.contains(f.getFileName().toString())).toList()) {
                Matcher literal = LITERAL.matcher(Files.readString(file));
                while (literal.find()) {
                    read++;
                    String text = literal.group(1);
                    if (PROMISE.matcher(text).find() && !ALLOWED.matcher(text).find()) {
                        found.add(file.getFileName() + ": " + text);
                    }
                }
            }
        }
        assertThat(read).as("the literals are really read").isGreaterThan(1000);
        assertThat(found).isEmpty();
    }

    @Test
    void theCheckKnowsAPromiseWhenItSeesOne() {
        assertThat(List.of("BTC will rise", "guaranteed profit", "цена вырастет", "SOL пойдёт вверх", "Покупай сейчас")).allMatch(t -> PROMISE.matcher(t).find());
        assertThat(List.of("BTC is up 5%", "Где рынок проснулся", "цена прошла вдвое больше")).noneMatch(t -> PROMISE.matcher(t).find());
    }
}
