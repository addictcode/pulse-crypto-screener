package dev.pulse.ask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.pulse.signal.Text;

/**
 * Finds the coin and the topic of a question written in English or Russian. Plain rules on purpose:
 * they cost nothing, answer at once and work without the model.
 */
final class QuestionParser {

    static final int MAX_LENGTH = 200;

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern WORD = Pattern.compile("\\$?[\\p{L}\\p{N}]+(?:['’][\\p{L}]+)?");
    private static final Pattern CYRILLIC = Pattern.compile("[а-яё]", FLAGS);
    private static final Pattern TICKER = Pattern.compile("[A-Z][A-Z0-9]{1,14}");
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\p{L}\\p{N}.,])(\\d{1,3}(?:[ \\u00a0,]\\d{3})+(?:\\.\\d+)?|\\d+(?:[.,]\\d+)?)\\s*(%|процент\\p{L}*|percent|k\\b|к\\b|тыс\\p{L}*)?(?![\\p{L}\\p{N}])", FLAGS);

    /** People write names, the exchange has tickers. A stem covers the Russian cases of the word. */
    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("биткоин", "BTC"), Map.entry("биткойн", "BTC"), Map.entry("битк", "BTC"), Map.entry("биток", "BTC"), Map.entry("bitcoin", "BTC"),
            Map.entry("эфир", "ETH"), Map.entry("ethereum", "ETH"), Map.entry("солан", "SOL"), Map.entry("solana", "SOL"),
            Map.entry("догико", "DOGE"), Map.entry("доге", "DOGE"), Map.entry("додж", "DOGE"), Map.entry("dogecoin", "DOGE"),
            Map.entry("рипл", "XRP"), Map.entry("ripple", "XRP"), Map.entry("тонко", "TON"), Map.entry("toncoin", "TON"),
            Map.entry("кардано", "ADA"), Map.entry("cardano", "ADA"), Map.entry("лайткоин", "LTC"), Map.entry("litecoin", "LTC"),
            Map.entry("авалан", "AVAX"), Map.entry("avalanche", "AVAX"), Map.entry("чейнлинк", "LINK"), Map.entry("chainlink", "LINK"),
            Map.entry("полкадот", "DOT"), Map.entry("polkadot", "DOT"), Map.entry("ноткоин", "NOT"), Map.entry("notcoin", "NOT"),
            Map.entry("пепе", "PEPE"), Map.entry("шиба", "SHIB"), Map.entry("shiba", "SHIB"), Map.entry("хайпер", "HYPE"), Map.entry("hyperliquid", "HYPE"));
    private static final Map<String, String> EXACT = Map.of("тон", "TON", "тона", "TON", "бнб", "BNB", "сол", "SOL", "трон", "TRX", "tron", "TRX", "бтц", "BTC");

    /** Listed coins that are also everyday English words: taken for a coin only as $ONE, or in a Russian question. */
    private static final Set<String> EVERYDAY = Set.of("a", "i", "s", "t", "w", "c", "d", "g", "h", "m", "u", "x", "y", "id", "in", "is", "it", "me", "my", "or", "at", "on", "go",
            "the", "one", "not", "for", "now", "hot", "top", "any", "all", "how", "why", "who", "what", "when", "will", "did", "does", "has", "have", "was", "are", "can",
            "open", "move", "moves", "people", "bank", "gas", "sun", "safe", "super", "act", "play", "high", "low", "just", "flow", "fun", "home", "near", "sign", "alt",
            "magic", "portal", "rare", "form", "forth", "wall", "bid", "ask", "long", "short", "volume", "power", "light", "wet", "day", "today", "hour", "market",
            "usd", "usdt", "price", "up", "down", "bet", "bets", "order", "orders", "big", "large", "coin", "coins", "crypto", "with", "and", "after", "pump", "dump",
            "funding", "oi", "ai", "binance", "pulse", "tell", "if", "to", "of", "resolv", "life", "space", "book", "epic", "edge", "era", "basic", "ready", "mine", "common", "sharp",
            "fall", "falls", "falling", "rise", "rises", "rising", "drop", "drops", "below", "above", "under", "over", "say", "write", "happens", "happening", "happened", "going", "buy", "sell", "wake", "wakes", "waking", "awake", "active", "lively");

    private static final List<Map.Entry<Topic, Pattern>> TOPICS = List.of(
            topic(Topic.ALERT, "\\bнапиши|\\bсообщи|\\bпредупред|\\bуведоми|\\bдай знать|\\bалерт|\\bскажи,? (когда|если)|\\balert|\\bnotify|\\bping me|\\blet me know|\\b(tell|text|write|message|warn)( to)? me (when|if)"),
            topic(Topic.LEVELS, "\\bуров(ень|ня|ни|ней)\\b|\\bподдержк|\\bсопротивлен|\\bстен[аыу]?\\b|\\bкрупн\\p{L}+ (заявк|ордер)|\\bзаявк|\\bстакан|\\bsupport|\\bresistance|\\blevels?\\b|\\bwalls?\\b|\\b(large|big) orders?|\\border book"),
            // "what usually happens after" asks about the past, however much it sounds like the future
            topic(Topic.AFTER, "\\bпосле (так|эт|памп|дамп|резк|рост|паден|всплеск)|\\bчто (обычно )?(бывает|было) (после|дальше|потом)|\\bкак часто|\\bстатистик|\\b(usually )?happens? (after|next)|\\bafter (such|this|that|a |events?|pump|dump|moves?)|\\bhow often|\\bstatistic|\\btrack record"),
            topic(Topic.FORECAST, "\\bвыраст|\\bупад[её]т|\\bупадут|\\bбудет\\b|\\bбудут\\b|\\bпойд[её]т|\\bпрогноз|\\bпокупать|\\bкупить|\\bпродавать|\\bпродать|\\bстоит ли|\\bзаходить|\\bвойти\\b|\\bвходить|\\bвыходить|\\bшортить|\\bлонговать|\\bлонг или|\\bшорт или|\\bожидать|\\bжд[её]т|\\bдойд[её]т|\\bзавтра|\\bцел[ьи]\\b"
                    + "|\\bwill\\b|\\bshould\\b|\\bforecast|\\bpredict|\\bprediction|\\bbuy\\b|\\bsell\\b|\\blong or short|\\bshort or long|\\bgoing to\\b|\\btarget|\\btomorrow|\\bworth\\b|\\bnext week"),
            topic(Topic.LIQUIDATIONS, "\\bликвид|\\bliquidat|\\bliqs?\\b|\\brekt"),
            topic(Topic.FUNDING, "\\bфандинг|\\bfunding"),
            topic(Topic.OPEN_INTEREST, "\\bоткрыт\\p{L}+ (интерес|позиц)|\\bпозици|\\bopen (interest|positions)|\\boi\\b|\\bои\\b"),
            topic(Topic.VOLUME, "\\bоб[ъь][её]м|\\bоборот|\\bvolume|\\bturnover"),
            topic(Topic.WHY, "\\bпочему|\\bзачем|\\bиз-за чего|\\bот чего|\\bс чего|\\bпричин|\\bwhy\\b|\\bwhat (caused|made)|\\breason"),
            topic(Topic.WAKING, "\\bожив|\\bожил|\\bпросн|\\bпросып|\\bживее|\\bразмашист|\\bактивн|\\bwak(e|es|ing)\\b|\\bwoke|\\bawake|\\blivel(y|ier|iest)|\\bmost active|\\bactive (coins?|pairs?)"),
            topic(Topic.GAINERS, "\\b(что|кто|какие|какая)( \\p{L}+){0,2} (раст[её]т|растут|выросл[аио]|пампит\\p{L}*|взлетел\\p{L}*)|\\bтоп рост|\\bлидер\\p{L}* рост|\\bрастущ|\\bgainers?|\\b(is|are|what's|coins?) (pumping|rising|up|mooning|gaining)\\b|\\bwent up"),
            topic(Topic.LOSERS, "\\b(что|кто|какие|какая)( \\p{L}+){0,2} (падает|падают|упал[аио]?|сливают\\p{L}*|рухнул\\p{L}*)|\\bтоп паден|\\bлидер\\p{L}* паден|\\bпадающ|\\blosers?|\\b(is|are|what's|coins?) (dumping|falling|down|crashing|losing)\\b|\\bwent down"),
            topic(Topic.OVERVIEW, "\\bчто (там )?(с|со|у|по|сейчас|происходит|случилось|творится|нового|на)\\b|\\bкак (там|дела)|\\bрын(ок|ке|ка|ком)\\b|\\bкрипт|\\bобстановк|\\bпокажи|\\bрасскажи|\\bwhat's (up|happening|going on|new)|\\bwhat is (up|happening|going on|new)|\\bhow('s| is)|\\bmarket|\\bcrypto|\\bshow me|\\btell me about"));

    private static final Pattern DOWN = Pattern.compile("\\bниже|\\bупад|\\bпаден|\\bпросад|\\bопуст|\\bbelow|\\bunder\\b|\\bfalls?\\b|\\bdrops?\\b|\\bdown\\b|\\bloses?\\b", FLAGS);
    private static final Pattern UP = Pattern.compile("\\bвыше|\\bвыраст|\\bподним|\\bрост|\\bпробь|\\babove|\\bover\\b|\\brises?\\b|\\bup\\b|\\bgains?\\b|\\bgrows?\\b|\\bbreaks?\\b", FLAGS);

    private QuestionParser() {
    }

    private static Map.Entry<Topic, Pattern> topic(Topic topic, String words) {
        return Map.entry(topic, Pattern.compile(words, FLAGS));
    }

    /**
     * @param about  the pair the conversation is about, for "why?" after "what's up with INIT?"; may be null
     * @param listed whether the exchange has the pair
     */
    static Question parse(String raw, String about, Predicate<String> listed) {
        String text = clean(raw);
        Coin coin = coin(text, listed);
        Topic topic = TOPICS.stream().filter(t -> t.getValue().matcher(text).find()).map(Map.Entry::getKey).findFirst().orElse(null);
        if (coin != null && coin.symbol() == null) {
            return new Question(text, Topic.UNKNOWN, null, coin.word(), null);
        }
        boolean marketWide = topic == Topic.GAINERS || topic == Topic.LOSERS || topic == Topic.WAKING
                || Pattern.compile("\\bрын(ок|ке|ка|ком)\\b|\\bкрипт|\\bвсе(х|м)?\\b|\\bmarket|\\bcrypto|\\beveryone|\\bwhich coins|\\bкаки\\p{L}+ монет", FLAGS).matcher(text).find();
        String symbol = coin != null ? coin.symbol() : marketWide || about == null || !listed.test(about) ? null : about;
        if (symbol != null) {
            // "is SOL falling?" is about SOL, not about the list of losers
            topic = topic == null || topic == Topic.GAINERS || topic == Topic.LOSERS ? Topic.OVERVIEW : topic;
        } else if (topic == null) {
            topic = Topic.UNKNOWN;
        }
        return new Question(text, topic, symbol, null, topic == Topic.ALERT ? level(text, coin) : null);
    }

    /** One line, without control characters and markup, cut to a length nobody needs more than. */
    static String clean(String raw) {
        String line = raw.replaceAll("[\\p{Cntrl}<>{}]+", " ").replaceAll("\\s+", " ").strip();
        return line.length() > MAX_LENGTH ? line.substring(0, MAX_LENGTH).strip() : line;
    }

    /** @param symbol null when the word looks like a ticker but there is no such pair */
    private record Coin(String word, String symbol) {
    }

    private static Coin coin(String text, Predicate<String> listed) {
        boolean russian = CYRILLIC.matcher(text).find();
        List<String> words = new ArrayList<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            words.add(m.group());
        }
        // $INIT first: nobody writes it by accident
        for (String word : words) {
            if (word.startsWith("$") && word.length() > 1 && !Character.isDigit(word.charAt(1))) {
                String base = base(word.substring(1));
                return new Coin(base, pair(base, listed));
            }
        }
        boolean shouting = text.equals(text.toUpperCase(Locale.ROOT));
        for (String word : words) {
            String base = base(word);
            boolean everyday = !russian && EVERYDAY.contains(word.toLowerCase(Locale.ROOT));
            if (!shouting && !everyday && word.equals(word.toUpperCase(Locale.ROOT)) && !word.chars().allMatch(Character::isDigit) && pair(base, listed) != null) {
                return new Coin(base, pair(base, listed));
            }
        }
        for (String word : words) {
            String lower = word.toLowerCase(Locale.ROOT);
            String named = EXACT.containsKey(lower) ? EXACT.get(lower)
                    : NAMES.entrySet().stream().filter(e -> lower.startsWith(e.getKey())).map(Map.Entry::getValue).findFirst().orElse(null);
            if (named != null && pair(named, listed) != null) {
                return new Coin(named, pair(named, listed));
            }
        }
        for (String word : words) {
            if (word.chars().allMatch(Character::isDigit) || !russian && EVERYDAY.contains(word.toLowerCase(Locale.ROOT))
                    || russian && Set.of("oi", "k", "usd", "usdt", "pulse", "binance").contains(word.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String symbol = pair(base(word), listed);
            if (symbol != null) {
                return new Coin(base(word), symbol);
            }
        }
        // written like a ticker, but Binance futures have no such pair
        return shouting ? null : words.stream()
                .filter(w -> TICKER.matcher(w).matches() && !EVERYDAY.contains(w.toLowerCase(Locale.ROOT)) && !Set.of("RSI", "TP", "SL", "ATH", "DEX", "ETF", "NFT", "USA", "US", "FED").contains(w))
                .findFirst().map(w -> new Coin(base(w), null)).orElse(null);
    }

    private static String base(String word) {
        String upper = word.toUpperCase(Locale.ROOT);
        return upper.endsWith("USDT") && upper.length() > 4 ? Text.base(upper) : upper;
    }

    /** Cheap coins trade by the thousand: PEPE is 1000PEPEUSDT. */
    private static String pair(String base, Predicate<String> listed) {
        for (String prefix : List.of("", "1000", "1000000")) {
            if (listed.test(prefix + base + "USDT")) {
                return prefix + base + "USDT";
            }
        }
        return null;
    }

    private static Question.Level level(String text, Coin coin) {
        String rest = coin == null ? text : text.replace(coin.word(), " ");
        int direction = DOWN.matcher(rest).find() ? -1 : UP.matcher(rest).find() ? 1 : 0;
        Matcher m = NUMBER.matcher(rest);
        if (!m.find()) {
            return null;
        }
        double value = number(m.group(1));
        String unit = m.group(2) == null ? "" : m.group(2).toLowerCase(Locale.ROOT);
        boolean percent = unit.startsWith("%") || unit.startsWith("п") || unit.startsWith("p");
        if (!percent && !unit.isEmpty()) {
            value *= 1000;
        }
        boolean usable = value > 0 && (!percent || direction != 0 && (direction > 0 || value < 100));
        return usable ? new Question.Level(value, percent, direction) : null;
    }

    private static double number(String raw) {
        String s = raw.replaceAll("[ \\u00a0]", "");
        boolean thousands = s.matches("[1-9]\\d{0,2}(,\\d{3})+(\\.\\d+)?");
        return Double.parseDouble(thousands ? s.replace(",", "") : s.replace(',', '.'));
    }
}
