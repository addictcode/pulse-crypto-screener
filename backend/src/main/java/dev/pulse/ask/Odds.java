package dev.pulse.ask;

import dev.pulse.signal.SignalType;

/**
 * What the price did an hour after events of one kind, all of them, the ones that went nowhere
 * included. The numbers are both halves of the archive study put together (research/signals-2026-10.md:
 * 91 days, 150 pairs). They are not taken from Pulse's own live record: a few days of a rising market
 * would show "three of four pumps went on", which says something about those days and not about pumps.
 *
 * @param kind   the event the numbers are about
 * @param events how many were measured
 * @param same   after how many of a hundred the price was further the same way an hour later
 */
public record Odds(SignalType kind, int events, int same) {

    static final int ALL = 60_329;

    /** @return null for a kind the study has no steady answer for */
    static Odds after(SignalType kind) {
        return switch (kind) {
            case PUMP -> new Odds(kind, 9_956, 44);
            case DUMP -> new Odds(kind, 9_247, 46);
            case VOLUME -> new Odds(kind, 40_816, 45);
            default -> null;
        };
    }
}
