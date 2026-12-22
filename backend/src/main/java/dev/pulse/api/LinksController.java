package dev.pulse.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.pulse.page.PartnerProperties;
import dev.pulse.explain.AiProperties;
import dev.pulse.premium.PremiumService;
import dev.pulse.telegram.TelegramLinks;
import lombok.RequiredArgsConstructor;

/** Where buttons on the site lead; empty fields hide them. */
@RestController
@RequiredArgsConstructor
public class LinksController {

    /**
     * @param partner the exchange's referral link, marked as advertising on the page; empty name: none
     * @param premium whether premium is on sale, so the site may link to its page
     * @param ai      whether questions go to the model, so the page can say so before the first one
     */
    public record SiteLinks(String bot, String channel, PartnerProperties partner, boolean premium, boolean ai) {
    }

    private final TelegramLinks telegram;
    private final PartnerProperties partner;
    private final PremiumService premium;
    private final AiProperties ai;

    @GetMapping("/api/links")
    public SiteLinks links() {
        TelegramLinks.Links links = telegram.links();
        return new SiteLinks(links.bot(), links.channel(), partner, premium.enabled(), ai.enabled());
    }
}
