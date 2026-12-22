package dev.pulse.explain;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the model wrote is shown only if it says nothing the facts do not: every number comes from
 * them, and there is no forecast and no advice. Strict on purpose: a refused text costs nothing,
 * the rules have one ready.
 */
final class ExplanationCheck {

    static final int MIN_LENGTH = 40;
    static final int MAX_LENGTH = 600;

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,\\u00a0\\u202f ]\\d+)*");
    private static final Pattern FORECAST_EN = Pattern.compile(
            "\\b(will|won't|likely|unlikely|probably|expect\\w*|forecast\\w*|predict\\w*|should|recommend\\w*|opportunit\\w*|target\\w*|"
                    + "going to|about to|may (rise|fall|continue|drop|recover)|could (rise|fall|continue|drop|recover)|"
                    + "(good|great|best) time|buy (now|it|the)|sell (now|it|the)|signals? (a|that|further))\\b", FLAGS);
    private static final Pattern FORECAST_RU = Pattern.compile(
            "(вырастет|выраст[уи]т|упад[её]т|упадут|пойд[её]т|продолжит|ожида|прогноз|вероятн|скорее всего|рекоменд|совету|"
                    + "\\bстоит (купить|продать|войти|выйти|ждать)|\\bпокупай|\\bпродавай|\\bкупите|\\bпродайте|можно ждать|"
                    + "может (вырасти|упасть|продолжить|пойти|развернуться|отскочить)|\\bбудет (расти|падать)|хороший момент|возможность)", FLAGS);

    private ExplanationCheck() {
    }

    /** The reason the pair of texts cannot be shown, or empty when it can. */
    static Optional<String> problem(String en, String ru, String facts) {
        for (String text : List.of(en, ru)) {
            if (text.length() < MIN_LENGTH || text.length() > MAX_LENGTH) {
                return Optional.of("length " + text.length());
            }
            if (text.contains("<") || text.contains("http") || text.contains("{{")) {
                return Optional.of("markup");
            }
        }
        Matcher forecast = FORECAST_EN.matcher(en);
        if (forecast.find()) {
            return Optional.of("forecast: " + forecast.group());
        }
        forecast = FORECAST_RU.matcher(ru);
        if (forecast.find()) {
            return Optional.of("forecast: " + forecast.group());
        }
        Set<String> known = numbers(facts);
        for (String text : List.of(en, ru)) {
            for (String number : numbers(text)) {
                if (!known.contains(number)) {
                    return Optional.of("a number that is not in the facts: " + number);
                }
            }
        }
        return Optional.empty();
    }

    /** Numbers as digits only with a dot: "1,234.5", "1 234,5" and "1234.50" are the same. */
    static Set<String> numbers(String text) {
        Set<String> found = new HashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            found.add(normal(m.group()));
        }
        return found;
    }

    private static String normal(String raw) {
        String s = raw.replaceAll("[\\u00a0\\u202f ]", "");
        // the last separator is the decimal point unless exactly three digits follow a comma: 85,000
        int last = Math.max(s.lastIndexOf('.'), s.lastIndexOf(','));
        if (last >= 0) {
            boolean thousands = s.charAt(last) == ',' && s.length() - last - 1 == 3 && !s.startsWith("0");
            String whole = s.substring(0, last).replaceAll("[.,]", "");
            String rest = s.substring(last + 1);
            s = thousands ? whole + rest : whole + "." + rest;
        }
        if (s.contains(".")) {
            s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return s;
    }
}
