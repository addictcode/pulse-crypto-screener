package dev.pulse.premium;

/**
 * How much one person may keep in the bot, and how many of their questions a day are answered in
 * the AI's words ({@code questions}, also the limit of a visitor of the site). The free numbers also hold while premium is not on
 * sale: they are there so one chat cannot fill the tables.
 */
public record PlanLimits(int watchlist, int alerts, int questions) {
}
