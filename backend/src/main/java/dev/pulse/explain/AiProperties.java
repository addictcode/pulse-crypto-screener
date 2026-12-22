package dev.pulse.explain;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Explanations written by Claude.
 *
 * @param enabled    false (the default): no client is made and no request is ever sent
 * @param dailyLimit requests to the model a day, UTC
 * @param maxAge     events older than this are explained by rules only
 */
@ConfigurationProperties("pulse.ai")
public record AiProperties(boolean enabled, String model, int dailyLimit, Duration maxAge, Duration timeout) {
}
