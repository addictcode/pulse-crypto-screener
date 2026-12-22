package dev.pulse.premium;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * Who has premium and until when. Payments arrive from the bot; anything that should behave
 * differently for premium asks {@link #active}: the limits of the bot and the AI's words in /why.
 */
@Service
@RequiredArgsConstructor
public class PremiumService {

    private final PremiumPaymentRepository payments;
    private final PremiumProperties properties;

    public boolean enabled() {
        return properties.enabled();
    }

    public PremiumProperties properties() {
        return properties;
    }

    /** The end of the chat's premium, if it has one now. */
    @Transactional(readOnly = true)
    public Optional<Instant> activeUntil(long chatId, Instant now) {
        return payments.findFirstByTelegramChatIdOrderByActiveUntilDesc(chatId)
                .map(PremiumPayment::getActiveUntil)
                .filter(until -> until.isAfter(now));
    }

    public boolean active(long chatId, Instant now) {
        return activeUntil(chatId, now).isPresent();
    }

    /** Someone who paid keeps the larger limits to the end of the period, even if the sale stops meanwhile. */
    @Transactional(readOnly = true)
    public PlanLimits limits(long chatId, Instant now) {
        return active(chatId, now) ? properties.paid() : properties.free();
    }

    /** What premium gives, one line each: the limits as they are, then the configured extras. */
    public List<String> perks(boolean ru, boolean ai) {
        List<String> lines = new ArrayList<>();
        PlanLimits free = properties.free();
        PlanLimits paid = properties.paid();
        lines.add(ru ? "До " + paid.watchlist() + " монет в избранном вместо " + free.watchlist()
                : "Up to " + paid.watchlist() + " coins on your watchlist instead of " + free.watchlist());
        lines.add(ru ? "До " + paid.alerts() + " ценовых алертов вместо " + free.alerts()
                : "Up to " + paid.alerts() + " price alerts instead of " + free.alerts());
        if (ai) {
            lines.add(ru ? "До " + paid.questions() + " ответов ИИ на вопросы в день вместо " + free.questions()
                    : "Up to " + paid.questions() + " AI answers to questions a day instead of " + free.questions());
            lines.add(ru ? "Объяснения событий от ИИ в команде /why" : "Events explained by AI in /why");
        }
        lines.addAll(ru ? properties.perksRu() : properties.perks());
        return lines;
    }

    /**
     * Whether a pre-checkout query is for our invoice at today's price: Telegram asks before taking
     * the Stars, and a stale invoice sent at another price must not go through.
     */
    public boolean acceptable(String payload, String currency, int amount) {
        return properties.enabled() && PremiumProperties.PAYLOAD.equals(payload) && "XTR".equals(currency)
                && amount == properties.priceStars();
    }

    /**
     * Records a successful payment and returns the new end of premium: a period from now, or from
     * the current end if premium is still running. The same charge twice changes nothing.
     */
    @Transactional
    public Instant recordPayment(long chatId, String chargeId, int stars, Instant now) {
        Optional<PremiumPayment> known = payments.findByChargeId(chargeId);
        if (known.isPresent()) {
            return known.get().getActiveUntil();
        }
        Instant from = activeUntil(chatId, now).orElse(now);
        Instant until = from.plus(Duration.ofDays(properties.days()));
        payments.save(new PremiumPayment(chatId, chargeId, stars, now, until));
        return until;
    }
}
