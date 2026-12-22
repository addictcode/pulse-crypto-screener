package dev.pulse.explain;

/** What happened, in plain words, in both languages; {@code ai} tells who wrote it. */
public record Explanation(String en, String ru, boolean ai) {

    public String in(boolean russian) {
        return russian ? ru : en;
    }
}
