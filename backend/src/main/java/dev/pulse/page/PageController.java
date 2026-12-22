package dev.pulse.page;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

/**
 * Parts of public pages as HTML, for the web server to put into its files (Caddyfile, httpInclude).
 * An address that names nothing answers 204, no content: Caddy's httpInclude fails on a 404 and the
 * visitor would get a 500, while an empty part lets the page's template answer a real "not found".
 */
@RestController
@RequestMapping("/api/page")
@RequiredArgsConstructor
public class PageController {

    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);
    private static final MediaType XML = new MediaType(MediaType.APPLICATION_XML, StandardCharsets.UTF_8);
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.-]{1,253}(:\\d{1,5})?");

    /** No prices yet, right after a start: "come back later" keeps a search engine from dropping the coins. */
    private static final ResponseEntity<String> STARTING = ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();

    private final PageService pages;

    @GetMapping("/coin/{base}")
    public ResponseEntity<String> coin(@PathVariable String base, @RequestParam(defaultValue = "body") String part,
                                       @RequestParam(defaultValue = "en") String lang, @RequestHeader("Host") String host) {
        return part("coin", pages.coin(base, "ru".equals(lang)), part, host);
    }

    @GetMapping("/top/{list}")
    public ResponseEntity<String> top(@PathVariable String list, @RequestParam(defaultValue = "body") String part,
                                      @RequestParam(defaultValue = "en") String lang, @RequestHeader("Host") String host) {
        return part("top", pages.top(list, "ru".equals(lang)), part, host);
    }

    /** The coin pages and the lists, in both languages, for /sitemap-coins.xml. */
    @GetMapping("/sitemap")
    public ResponseEntity<String> sitemap(@RequestHeader("Host") String host) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (TopList list : TopList.values()) {
            urls(xml, "/top/" + list.key + "/");
        }
        List<String> coins = pages.indexed();
        coins.forEach(base -> urls(xml, "/coin/" + Html.path(base) + "/"));
        return ResponseEntity.ok().contentType(XML).body(withHost(xml.append("</urlset>\n").toString(), host));
    }

    private static void urls(StringBuilder xml, String path) {
        for (String prefix : List.of("", "/ru")) {
            xml.append("<url><loc>https://").append(Html.HOST).append(prefix).append(path).append("</loc></url>\n");
        }
    }

    private ResponseEntity<String> part(String kind, Optional<PageService.Page> page, String part, String host) {
        return page.map(p -> switch (part) {
                    case "head" -> p.head();
                    case "hero" -> p.hero();
                    default -> p.body();
                })
                .map(html -> ResponseEntity.ok().contentType(HTML).body(withHost(html, host)))
                .orElseGet(() -> kind.equals("coin") && pages.indexed().isEmpty() ? STARTING : ResponseEntity.noContent().build());
    }

    /** The host is the visitor's word: anything that is not a plain name is left out of the page. */
    private static String withHost(String text, String host) {
        return text.replace(Html.HOST, HOST.matcher(host).matches() ? host : "localhost");
    }
}
