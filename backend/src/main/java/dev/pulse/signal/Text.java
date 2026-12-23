package dev.pulse.signal;

import java.util.Locale;

/**
 * Number formatting for signal text, matching what the web UI shows.
 */
public final class Text {

    private static final String MINUS = "−";

    private Text() {
    }

    /** BTCUSDT -> BTC */
    public static String base(String symbol) {
        return symbol.endsWith("USDT") ? symbol.substring(0, symbol.length() - 4) : symbol;
    }

    public static String price(double v) {
        int digits = v >= 1000 ? 1 : v >= 10 ? 2 : v >= 0.1 ? 4 : v >= 0.01 ? 5 : v >= 0.001 ? 6 : 7;
        return String.format(Locale.US, "%,." + digits + "f", v);
    }

    public static String usd(double v) {
        if (v >= 1e9) return String.format(Locale.US, "$%.2fB", v / 1e9);
        if (v >= 1e6) return String.format(Locale.US, "$%.1fM", v / 1e6);
        if (v >= 1e3) return String.format(Locale.US, "$%.1fK", v / 1e3);
        return String.format(Locale.US, "$%.0f", v);
    }

    /** The way money is written in Russian: $1,2 млрд, $7,3 млн, $650 тыс. */
    public static String usd(double v, boolean ru) {
        if (!ru) {
            return usd(v);
        }
        // the borders are where rounding would otherwise write "$1000 тыс." and "$1000,0 млн"
        if (v >= 999.95e6) return "$" + num(v / 1e9, 2, true) + " млрд";
        if (v >= 999.5e3) return "$" + num(v / 1e6, 1, true) + " млн";
        if (v >= 1e3) return "$" + num(v / 1e3, 0, true) + " тыс.";
        return "$" + num(v, 0, true);
    }

    /** Signed percent with a real minus sign: +2.84%, −0.21% */
    public static String pct(double v, int digits) {
        String abs = String.format(Locale.US, "%." + digits + "f%%", Math.abs(v));
        return (v > 0 ? "+" : v < 0 ? MINUS : "") + abs;
    }

    /** The same with a decimal comma in Russian: +2,84% */
    public static String pct(double v, int digits, boolean ru) {
        return ru ? pct(v, digits).replace('.', ',') : pct(v, digits);
    }

    /** 2,8 in Russian, 2.8 otherwise. */
    public static String num(double v, int digits, boolean ru) {
        return ru ? num(v, digits).replace('.', ',') : num(v, digits);
    }

    /** Unsigned magnitude: 2.8 */
    public static String num(double v, int digits) {
        return String.format(Locale.US, "%." + digits + "f", v);
    }
}
