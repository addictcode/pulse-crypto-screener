package dev.pulse.ask;

/**
 * A question taken apart.
 *
 * @param symbol  the pair it names, or null for the whole market
 * @param missing a coin it names that Binance futures do not have, or null
 * @param level   the price an alert should wait for, or null
 */
record Question(String text, Topic topic, String symbol, String missing, Level level) {

    /** Either an absolute price or a percent from the current one. */
    record Level(double value, boolean percent, int direction) {

        double from(double price) {
            return percent ? price * (1 + direction * value / 100) : value;
        }
    }
}
