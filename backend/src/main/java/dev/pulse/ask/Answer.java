package dev.pulse.ask;

import java.util.List;

import dev.pulse.signal.Signal;

/**
 * An answer, in the language of the page.
 *
 * @param symbol  the pair it is about, or null for the whole market
 * @param title   the answer in one line
 * @param text    the rest of it, a paragraph an entry
 * @param ai      who wrote {@code text}: the model, or the rules
 * @param canAi   whether asking again with {@code ai} may give the model's words
 * @param left    how many answers of the model this person has left today; null when it is off
 * @param figures the numbers the answer stands on
 * @param event   the event to mark on the chart, or null
 * @param odds    what usually followed such events, or null
 * @param past    the coin's own latest measured events, whatever came after them
 * @param coins   rows of a list, for a question about the market
 * @param alert   a price alert ready to be set, or null
 * @param next    what one could ask next
 */
public record Answer(String symbol, Topic topic, String title, List<String> text, boolean ai, boolean canAi, Integer left,
                     List<Figure> figures, Signal event, Odds odds, List<Signal> past, List<Row> coins, Alert alert, List<String> next) {

    /** @param tone up, down or empty: the colour of the number */
    public record Figure(String label, String value, String tone, String note) {
    }

    public record Row(String symbol, String price, String change, String tone) {
    }

    /** @param start what to pass to the bot in t.me/<bot>?start=, or null when a link cannot carry it */
    public record Alert(String symbol, double level, String start) {
    }

    Answer worded(List<String> words, Integer nowLeft) {
        return new Answer(symbol, topic, title, words, true, false, nowLeft, figures, event, odds, past, coins, alert, next);
    }

    Answer offering(boolean may, Integer nowLeft) {
        return new Answer(symbol, topic, title, text, ai, may, nowLeft, figures, event, odds, past, coins, alert, next);
    }
}
