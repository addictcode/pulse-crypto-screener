package dev.pulse.explain;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;

/** One client for everything that asks Claude; the key is read from ANTHROPIC_API_KEY. */
@Configuration
@ConditionalOnProperty(prefix = "pulse.ai", name = "enabled", havingValue = "true")
class ClaudeClient {

    @Bean(destroyMethod = "close")
    AnthropicClient anthropicClient(AiProperties config) {
        return AnthropicOkHttpClient.builder().fromEnv().timeout(config.timeout()).maxRetries(1).build();
    }
}
