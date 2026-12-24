package dev.pulse.market;

/**
 * One screener row as the frontend sees it. Percent values are already in percent
 * (1.5 means +1.5%), {@code null} means "not enough history yet".
 *
 * @param live the size of the last hour's move against this pair's usual hour: 2 is twice as far
 */
public record SymbolMetrics(
        String symbol,
        double price,
        Double ch1m,
        Double ch5m,
        Double ch15m,
        Double ch1h,
        Double ch24h,
        Double high24h,
        Double low24h,
        double vol24h,
        Double surge,
        Double natr,
        Double funding,
        Long nextFunding,
        Double oi,
        Double oiCh15m,
        double liq5m,
        Double live) {
}
