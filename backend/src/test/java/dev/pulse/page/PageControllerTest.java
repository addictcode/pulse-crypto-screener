package dev.pulse.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import dev.pulse.market.Candle;
import dev.pulse.market.Instrument;
import dev.pulse.market.Liquidation;
import dev.pulse.market.MarkPriceUpdate;
import dev.pulse.market.MarketStore;
import dev.pulse.market.PositionSide;
import dev.pulse.market.TickerUpdate;
import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalHistory;
import dev.pulse.signal.SignalType;

class PageControllerTest {

    private static final String HOST = "pulse.example";

    private final MarketStore market = new MarketStore();
    private final SignalHistory history = mock(SignalHistory.class);
    private final AtomicLong now = new AtomicLong(System.currentTimeMillis());
    private final PageController pages = new PageController(new PageService(market, history, now::get));

    @BeforeEach
    void market() {
        market.onInstruments(List.of(new Instrument("BTCUSDT", "BTC", "USDT"), new Instrument("WIFUSDT", "WIF", "USDT"),
                new Instrument("DUSTUSDT", "DUST", "USDT"), new Instrument("NEWUSDT", "NEW", "USDT"), new Instrument("币安人生USDT", "币安人生", "USDT")));
        ticker("BTCUSDT", 80_000, 82_000, 9e9);
        ticker("WIFUSDT", 1.2, 1, 9e7);
        ticker("DUSTUSDT", 3, 1, 1000);
        ticker("币安人生USDT", 0.2, 0.19, 8e6);
        when(history.recentFor(any(), anyInt())).thenReturn(List.of());
    }

    private void ticker(String symbol, double price, double open, double volume) {
        market.onTicker(new TickerUpdate(symbol, price, open, Math.max(price, open) * 1.01, Math.min(price, open) * 0.99, volume, now.get()));
    }

    private String coin(String base, String part, String lang) {
        return pages.coin(base, part, lang, HOST).getBody();
    }

    @Test
    void aCoinIsReadableWithoutScripts() {
        when(history.recentFor("BTCUSDT", PageService.EVENTS)).thenReturn(List.of(
                new Signal(1L, SignalType.DUMP, "BTCUSDT", now.get(), 80_000, 2.1, "BTC falls 2.1% in five minutes", "d", -1, 0.1, 0.2, 0.5)));

        assertThat(coin("BTC", "hero", "ru")).contains("<h1>BTC</h1>", "80,000.0", "−2,44%");
        assertThat(coin("BTC", "body", "ru")).contains("Последние события", "BTC падает на 2,1% за 5 минут", "+0,50%", "/ru/coin/WIF/", "/ru/top/funding/");
        assertThat(coin("BTC", "body", "en")).contains("BTC falls 2.1% in five minutes", "href=\"/coin/WIF/\"");
    }

    @Test
    void theHeadNamesTheAddressInOneSpelling() {
        assertThat(coin("btc", "head", "ru")).contains("rel=\"canonical\" href=\"https://pulse.example/ru/coin/BTC/\"",
                "hreflang=\"en\" href=\"https://pulse.example/coin/BTC/\"").doesNotContain("noindex");
        assertThat(coin("币安人生", "head", "en")).contains("https://pulse.example/coin/%E5%B8%81%E5%AE%89%E4%BA%BA%E7%94%9F/");
    }

    @Test
    void whatIsNotListedOrHasNoPriceHasNoContent() {
        for (String base : List.of("NOPE", "NEW", "<script>", "")) {
            var answer = pages.coin(base, "body", "en", HOST);
            assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
            assertThat(answer.getBody()).isNull();
        }
        assertThat(pages.top("nope", "body", "en", HOST).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void coinsAreNotDeclaredMissingBeforeTheMarketHasLoaded() {
        PageController starting = new PageController(new PageService(new MarketStore(), history, now::get));
        assertThat(starting.coin("BTC", "head", "en", HOST).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void aForgedHostDoesNotReachThePage() {
        assertThat(pages.coin("BTC", "head", "en", "evil\"><script>").getBody()).doesNotContain("<script", "evil").contains("https://localhost/coin/BTC/");
    }

    @Test
    void theListsAreSortedAndLeaveOutDust() {
        String gainers = pages.top("gainers", "body", "ru", HOST).getBody();
        assertThat(gainers).contains("WIF").doesNotContain("DUST").doesNotContain("/coin/BTC/");
        assertThat(gainers.indexOf("WIF")).isLessThan(gainers.indexOf("币安人生"));
        assertThat(pages.top("losers", "body", "en", HOST).getBody()).contains("/coin/BTC/").doesNotContain("/coin/WIF/");

        market.onMarkPrice(new MarkPriceUpdate("WIFUSDT", 1.2, -0.004, now.get(), now.get()));
        now.addAndGet(PageService.TTL_MS);
        assertThat(pages.top("funding", "body", "en", HOST).getBody()).contains("/coin/WIF/");
    }

    @Test
    void theWakingListHasPairsWithAnHourTwiceTheirUsual() {
        assertThat(pages.top("waking", "body", "ru", HOST).getBody()).contains("Данные собираются").doesNotContain("/coin/WIF/");

        MarketStore day = new MarketStore();
        PageController known = new PageController(new PageService(day, history, now::get));
        List<String> symbols = List.of("CALMUSDT", "WIDEUSDT", "THINUSDT");
        day.onInstruments(symbols.stream().map(s -> new Instrument(s, s.replace("USDT", ""), "USDT")).toList());
        for (String symbol : symbols) {
            double last = symbol.equals("CALMUSDT") ? 100.5 : 104;
            day.onDayHistory(symbol, bars(313, 5, 0));
            day.onCandleHistory(symbol, bars(60, 1, last));
            day.onTicker(new TickerUpdate(symbol, last, 100, 105, 99, symbol.equals("THINUSDT") ? 1000 : 9e7, now.get()));
        }
        assertThat(known.top("waking", "body", "ru", HOST).getBody()).contains("/coin/WIDE/", "К обычному", "×4,", "+4,00%").doesNotContain("CALM", "THIN");
        assertThat(known.coin("WIDE", "body", "en", HOST).getBody()).contains("Last hour to usual");
    }

    /** Closes that go 1% up and back every hour, ending now; {@code last}, if given, is where the final bar closes. */
    private List<Candle> bars(int count, int minutes, double last) {
        long step = minutes * 60_000L;
        long end = now.get() / 300_000 * 300_000;
        List<Candle> out = new ArrayList<>();
        for (int k = count; k >= 1; k--) {
            double p = last > 0 ? k == 1 ? last : 100 : k / 12 % 2 == 0 ? 100 : 101;
            out.add(new Candle(end - k * step, last > 0 ? 100 : p, p, p, p, 1, true));
        }
        return out;
    }

    @Test
    void liquidationsShowTheLargestFirst() {
        market.onLiquidation(new Liquidation("WIFUSDT", PositionSide.LONG, 1, 1_000, now.get()));
        market.onLiquidation(new Liquidation("BTCUSDT", PositionSide.SHORT, 80_000, 2, now.get()));
        String page = pages.top("liquidations", "body", "ru", HOST).getBody();
        assertThat(page).contains("$160 тыс.", "на падение", "на рост");
        assertThat(page.indexOf("/coin/BTC/")).isLessThan(page.indexOf("/coin/WIF/"));
    }

    @Test
    void theSitemapListsCoinsInBothLanguages() {
        assertThat(pages.sitemap(HOST).getBody()).contains("<loc>https://pulse.example/coin/BTC/</loc>", "<loc>https://pulse.example/ru/coin/BTC/</loc>",
                "<loc>https://pulse.example/ru/top/gainers/</loc>");
    }

    @Test
    void aCrawlerCostsOneBuild() {
        for (int i = 0; i < 20; i++) {
            coin("BTC", "head", "en");
            coin("BTC", "body", "en");
        }
        verify(history, times(1)).recentFor("BTCUSDT", PageService.EVENTS);
    }
}
