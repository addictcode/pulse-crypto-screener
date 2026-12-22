package dev.pulse.api;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import dev.pulse.ask.Answer;
import dev.pulse.ask.AskService;
import dev.pulse.config.ClientAddress;
import dev.pulse.premium.PremiumService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

/**
 * {@code POST /api/ask}: a question about a coin or the market. POST, so what people ask stays out
 * of addresses and access logs.
 */
@RestController
@RequiredArgsConstructor
public class AskController {

    /**
     * @param symbol the pair the conversation is about, for a question that names none
     * @param ai     true: wait for the model's words; otherwise the rules' answer at once
     */
    public record Request(@NotBlank @Size(max = 500) String q, @Size(max = 40) String symbol, String lang, Boolean ai) {
    }

    private final AskService ask;
    private final PremiumService premium;

    @PostMapping("/api/ask")
    public ResponseEntity<Answer> ask(@Valid @RequestBody Request request, HttpServletRequest http) {
        var asker = new AskService.Asker("ip " + ClientAddress.of(http), premium.properties().free().questions());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ask.ask(request.q(), request.symbol(), "ru".equals(request.lang()), asker, Boolean.TRUE.equals(request.ai())));
    }
}
