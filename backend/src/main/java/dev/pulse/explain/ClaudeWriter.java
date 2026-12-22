package dev.pulse.explain;

import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Claude behind {@link EventWriter}. The answer is held to a schema with the two languages, and a
 * request the model declines goes to a fallback model on Anthropic's side.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "pulse.ai", name = "enabled", havingValue = "true")
class ClaudeWriter implements EventWriter {

    /** The schema of the answer. */
    record Answer(String english, String russian) {
    }

    static final String SYSTEM = """
            You explain one event on the crypto futures market to a person who does not trade.
            You get the facts of the event, one per line. Write two or three short sentences: what \
            happened, what this kind of event means, and whether it is unusual for this coin.

            The text goes to a public page that promises facts and no forecasts, so:
            - use only the facts given, and only the numbers written there; never calculate new ones;
            - the cause is unknown unless the facts state it: do not guess at news, whales or intentions;
            - describe what has already happened; say nothing about where the price goes next;
            - give no advice.

            Explain a term the first time you use it, in a few words. Plain text without markup.
            Write the same content in English and in Russian. The Russian should read as if written \
            in Russian, address nobody, and use no long dashes.""";

    private final AnthropicClient client;
    private final AiProperties config;

    ClaudeWriter(AiProperties config) {
        this.config = config;
        this.client = AnthropicOkHttpClient.builder().fromEnv().timeout(config.timeout()).maxRetries(1).build();
        log.info("AI explanations: on, {}, up to {} a day", config.model(), config.dailyLimit());
    }

    @Override
    public Optional<Words> write(String facts) {
        StructuredMessageCreateParams<Answer> params = MessageCreateParams.builder()
                .model(config.model())
                .maxTokens(4_000)
                .system(SYSTEM)
                .addUserMessage(facts)
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .outputConfig(Answer.class, BetaOutputConfig.Effort.LOW)
                .build();
        var response = client.beta().messages().create(params);
        BetaStopReason stop = response.stopReason().orElse(null);
        if (!BetaStopReason.END_TURN.equals(stop)) {
            log.warn("AI explanations: no usable answer, stopped by {}", stop);
            return Optional.empty();
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .reduce((earlier, last) -> last)
                .map(text -> new Words(text.text().english().strip(), text.text().russian().strip()));
    }

    @PreDestroy
    void close() {
        client.close();
    }
}
