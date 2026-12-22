package dev.pulse.page;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import dev.pulse.signal.Text;

/** Small pieces of the server's HTML. Whatever comes from outside goes through {@link #esc}. */
final class Html {

    /** Replaced by the address the visitor used; pages are cached without it. */
    static final String HOST = "%HOST%";

    private Html() {
    }

    static String esc(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                // the web server runs the result through its own templates
                .replace("{{", "{&#123;");
    }

    static String path(String base) {
        return URLEncoder.encode(base, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String prefix(boolean ru) {
        return ru ? "/ru" : "";
    }

    static String coin(String symbol, boolean ru) {
        String base = Text.base(symbol);
        return "<a href=\"" + prefix(ru) + "/coin/" + path(base) + "/\">" + esc(base) + "</a>";
    }

    /** A percent with the colour the whole site gives it. */
    static String change(Double pct, int digits, boolean ru) {
        if (pct == null) {
            return "<span class=\"flat\">–</span>";
        }
        String text = Text.pct(pct, digits);
        return "<span class=\"" + (pct > 0 ? "up" : pct < 0 ? "down" : "flat") + "\">" + (ru ? text.replace('.', ',') : text) + "</span>";
    }

    /** The head of a page: what a search engine and a link preview read. */
    static String head(String title, String description, String path, boolean ru, boolean index) {
        String en = "https://" + HOST + path;
        String rus = "https://" + HOST + "/ru" + path;
        return String.format(Locale.ROOT, """
                <title>%1$s</title>
                <meta name="description" content="%2$s">
                <meta property="og:title" content="%1$s">
                <meta property="og:description" content="%2$s">
                <meta property="og:url" content="%3$s">
                <meta property="og:locale" content="%4$s">
                <link rel="canonical" href="%3$s">
                <link rel="alternate" hreflang="en" href="%5$s">
                <link rel="alternate" hreflang="ru" href="%6$s">
                <link rel="alternate" hreflang="x-default" href="%5$s">
                %7$s""", esc(title), esc(description), ru ? rus : en, ru ? "ru_RU" : "en_US", en, rus,
                index ? "" : "<meta name=\"robots\" content=\"noindex, follow\">\n");
    }
}
