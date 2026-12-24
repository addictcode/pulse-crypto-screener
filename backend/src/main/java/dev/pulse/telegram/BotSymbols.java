package dev.pulse.telegram;

import static dev.pulse.telegram.BotTexts.w;

import java.util.Locale;

import dev.pulse.market.MarketStore;
import dev.pulse.signal.Text;
import lombok.RequiredArgsConstructor;

/** Finds the pair a person means. */
@RequiredArgsConstructor
final class BotSymbols {

    private final MarketStore market;

    /** "wif", "WIF/USDT" and "WIFUSDT" all mean WIFUSDT. */
    String find(String arg, boolean ru) {
        if (arg == null) {
            throw new IllegalArgumentException(w(ru, "Which pair? e.g. /watch WIF.", "Какая пара? Например, /watch WIF."));
        }
        String symbol = arg.toUpperCase(Locale.ROOT).replace("/", "").replace("-", "");
        if (!symbol.endsWith("USDT")) {
            symbol += "USDT";
        }
        if (!market.isListed(symbol)) {
            throw new IllegalArgumentException(w(ru, Text.base(symbol) + " is not a Binance USDT perpetual.", Text.base(symbol) + ": такой пары нет среди USDT-фьючерсов Binance."));
        }
        return symbol;
    }
}
