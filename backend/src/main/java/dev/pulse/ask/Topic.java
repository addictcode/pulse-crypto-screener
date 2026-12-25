package dev.pulse.ask;

/**
 * What a question is about. {@code ai} tells whether the model may word the answer: a question
 * about the future is answered by rules only, so no wording of the model can turn into a forecast.
 */
public enum Topic {
    /** "What's up with INIT?" */
    OVERVIEW(true),
    /** "Why is it falling?" */
    WHY(true),
    VOLUME(true),
    OPEN_INTEREST(true),
    FUNDING(true),
    LIQUIDATIONS(true),
    /** "What happens after such a pump?" */
    AFTER(true),
    /** "Will it go up?", "should I buy?" */
    FORECAST(false),
    /** "Where is the support?": Pulse shows the large orders that really stand in the book. */
    LEVELS(false),
    /** "Tell me when BTC falls below 80000" */
    ALERT(false),
    GAINERS(false),
    LOSERS(false),
    /** "What is waking up?": pairs whose last hour is far wider than their usual one. */
    WAKING(false),
    /** Nothing Pulse knows about, or a coin it does not have. */
    UNKNOWN(false);

    final boolean ai;

    Topic(boolean ai) {
        this.ai = ai;
    }
}
