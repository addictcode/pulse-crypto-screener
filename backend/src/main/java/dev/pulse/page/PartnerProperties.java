package dev.pulse.page;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * An exchange's referral link for the coin pages, which mark it as advertising.
 *
 * @param url https address; {base} becomes the coin. Anything else than https is treated as unset
 */
@ConfigurationProperties("pulse.partner")
public record PartnerProperties(String name, String url) {

    public PartnerProperties {
        boolean usable = name != null && !name.isBlank() && url != null && url.strip().startsWith("https://");
        name = usable ? name.strip() : "";
        url = usable ? url.strip() : "";
    }
}
