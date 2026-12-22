package dev.pulse.premium;

/**
 * How much one person may keep in the bot. The free numbers also hold while premium is not on
 * sale: they are there so one chat cannot fill the tables.
 */
public record PlanLimits(int watchlist, int alerts) {
}
