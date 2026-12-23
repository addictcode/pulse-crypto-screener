package dev.pulse.premium;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paid premium through Telegram Stars.
 *
 * @param enabled     false (the default): /premium says it is not on sale and no invoice is ever sent
 * @param priceStars  price of one period in Telegram Stars
 * @param days        how long one payment lasts; paying before the end adds to it
 * @param perks       more lines for /premium. What the limits give is written by {@link PremiumService#perks}
 *                    from the numbers below, so the words cannot promise something else
 * @param perksRu     the same lines in Russian; empty: the English ones
 * @param free        limits of everyone, also while premium is not on sale
 * @param paid        limits with premium
 */
@ConfigurationProperties("pulse.premium")
public record PremiumProperties(boolean enabled, int priceStars, int days, String title, String description, List<String> perks,
                                List<String> perksRu, PlanLimits free, PlanLimits paid) {

    /** What the invoice carries and the payment brings back, to tell our invoices from anything else. */
    public static final String PAYLOAD = "pulse-premium";

    public PremiumProperties {
        perks = perks == null ? List.of() : List.copyOf(perks);
        perksRu = perksRu == null || perksRu.isEmpty() ? perks : List.copyOf(perksRu);
        free = free == null ? new PlanLimits(50, 50, 3) : free;
        paid = paid == null ? new PlanLimits(300, 300, 50) : paid;
        title = title == null ? "Pulse Premium" : title;
        description = description == null ? "" : description;
    }
}
