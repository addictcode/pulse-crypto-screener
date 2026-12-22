package dev.pulse.ask;

import java.util.Optional;

/** Something that answers a question from facts. An interface so tests need no network. */
interface AnswerWriter {

    /** Empty when there is nothing usable: a refusal, a cut-off answer, a question about something else. Throws when the request failed. */
    Optional<String> answer(String question, String facts, boolean ru);
}
