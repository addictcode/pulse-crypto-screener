package dev.pulse.alert;

/** Why an alert was not set. The message is in English; {@link #reason} lets the bot say it in the person's language. */
public class AlertRejected extends IllegalArgumentException {

    public enum Reason { NOT_A_PRICE, CURRENT_PRICE, LIMIT, DUPLICATE }

    private final Reason reason;

    AlertRejected(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
