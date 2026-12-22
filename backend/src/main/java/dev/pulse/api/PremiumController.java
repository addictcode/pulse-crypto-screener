package dev.pulse.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.pulse.explain.ExplainService;
import dev.pulse.premium.PremiumProperties;
import dev.pulse.premium.PremiumService;
import lombok.RequiredArgsConstructor;

/** What the page /premium/ shows. The price and the list come from the settings, never from the page. */
@RestController
@RequiredArgsConstructor
public class PremiumController {

    public record Offer(boolean enabled, int stars, int days, List<String> perksEn, List<String> perksRu) {
    }

    private final PremiumService premium;
    private final ExplainService explain;

    @GetMapping("/api/premium")
    public Offer offer() {
        PremiumProperties p = premium.properties();
        // a price of something not on sale would be a promise nobody made
        return premium.enabled()
                ? new Offer(true, p.priceStars(), p.days(), premium.perks(false, explain.aiEnabled()), premium.perks(true, explain.aiEnabled()))
                : new Offer(false, 0, 0, List.of(), List.of());
    }
}
