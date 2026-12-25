package dev.pulse.stream;

import java.util.HashSet;
import java.util.Set;

/**
 * Which pairs one browser has on its screen. Those reach it at every tick, all the others every
 * few seconds. A browser that never says what it shows (a page opened before this existed, a
 * script) keeps getting everything at every tick.
 * <p>
 * A pair that left the screen stays in the fast lane until the next slow tick. The slow lane sends
 * what differs from its own previous tick, so a price that moved and came back in between would
 * otherwise never be put right in a browser that saw only the first half.
 */
final class Focus {

    /** null until the browser has said something: everything is on its screen. */
    private Set<String> wanted;
    /** What this tick sends fast; null for everything. */
    private Set<String> fast;

    synchronized void on(Set<String> symbols) {
        wanted = Set.copyOf(symbols);
        if (fast != null) {
            Set<String> both = new HashSet<>(fast);
            both.addAll(wanted);
            fast = both;
        }
    }

    /** The pairs to send now, or null for all of them. */
    synchronized Set<String> fast() {
        return fast;
    }

    /** After a slow tick this browser knows what everyone knows: from here its own choice holds. */
    synchronized void settle() {
        fast = wanted;
    }
}
