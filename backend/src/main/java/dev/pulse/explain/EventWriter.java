package dev.pulse.explain;

import java.util.Optional;

/** Something that can put an event's facts into words. An interface so tests need no network. */
interface EventWriter {

    record Words(String en, String ru) {
    }

    /** Empty when there is nothing usable: a refusal, a cut-off answer. Throws when the request itself failed. */
    Optional<Words> write(String facts);
}
