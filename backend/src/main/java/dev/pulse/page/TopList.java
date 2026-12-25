package dev.pulse.page;

import java.util.Arrays;
import java.util.Optional;

/** The live lists at /top/: the words of each page, in both languages. */
enum TopList {
    WAKING("waking", "Waking up", "Оживают",
            "Crypto futures waking up now", "Монеты, которые сейчас оживают",
            "Coins on Binance futures whose last hour is at least twice as wide as their usual hour, live.",
            "Монеты на фьючерсах Binance, у которых последний час минимум вдвое размашистее их обычного часа, в реальном времени.",
            "×2 means that in the last hour the price travelled twice as far as in an average hour of the day before, up or down. It says where the market is awake, not where the price goes next. Pairs that trade less than $5M a day are left out.",
            "×2 значит, что за последний час цена прошла вдвое больше, чем в среднем за час предыдущих суток, вверх или вниз. Это о том, где рынок проснулся, а не о том, куда пойдёт цена. Пары с оборотом меньше $5M в сутки не показаны."),
    GAINERS("gainers", "Top gainers", "Растут сильнее всех",
            "Top crypto futures gainers today", "Топ растущих монет сегодня",
            "Coins on Binance futures that rose the most in 24 hours, live.",
            "Монеты на фьючерсах Binance, которые выросли сильнее всех за сутки, в реальном времени.",
            "A large rise in a day says how far the price went, not where it goes next. Pairs that trade less than $5M a day are left out: their price moves on a single order.",
            "Большой рост за сутки говорит, сколько цена уже прошла, а не куда она пойдёт. Пары с оборотом меньше $5M в сутки не показаны: их цену сдвигает одна заявка."),
    LOSERS("losers", "Top losers", "Падают сильнее всех",
            "Top crypto futures losers today", "Топ падающих монет сегодня",
            "Coins on Binance futures that fell the most in 24 hours, live.",
            "Монеты на фьючерсах Binance, которые упали сильнее всех за сутки, в реальном времени.",
            "A deep fall is not a discount by itself: the list shows what happened over the day. Pairs that trade less than $5M a day are left out.",
            "Глубокое падение само по себе не скидка: список показывает, что произошло за сутки. Пары с оборотом меньше $5M в сутки не показаны."),
    VOLUME("volume", "Most traded", "Самые торгуемые",
            "Most traded crypto futures", "Самые торгуемые фьючерсы на криптовалюты",
            "Binance futures with the largest trading volume in 24 hours, live.",
            "Фьючерсы Binance с самым большим оборотом за сутки, в реальном времени.",
            "Volume is how much money changed hands. The larger it is, the easier it is to enter and leave a trade without moving the price.",
            "Оборот это сколько денег прошло через торги. Чем он больше, тем легче войти в сделку и выйти из неё, не сдвинув цену."),
    FUNDING("funding", "Extreme funding", "Крайний фандинг",
            "Crypto funding rates: the most extreme now", "Фандинг криптовалют: самые крайние ставки сейчас",
            "Binance futures whose funding rate is furthest from zero right now.",
            "Фьючерсы Binance, у которых ставка фандинга сейчас дальше всего от нуля.",
            "Funding is a fee between traders. Above zero, those betting on a rise pay those betting on a fall; below zero it is the other way round.",
            "Фандинг это плата между трейдерами. Выше нуля платят те, кто ставит на рост, ниже нуля платят те, кто ставит на падение."),
    LIQUIDATIONS("liquidations", "Largest liquidations", "Крупные ликвидации",
            "Crypto liquidations today, live", "Ликвидации криптовалют сегодня, в реальном времени",
            "The largest of the latest liquidations on Binance futures and the market's total.",
            "Самые крупные из последних ликвидаций на фьючерсах Binance и сумма по рынку.",
            "A liquidation is a leveraged trade the exchange closed by force because its deposit ran out. Binance reports at most one liquidation per pair a second, so the true sum is larger.",
            "Ликвидация это сделка с плечом, которую биржа закрыла принудительно, потому что залог кончился. Binance сообщает не больше одной ликвидации на пару в секунду, поэтому настоящая сумма больше.");

    final String key;
    private final String[] words;

    TopList(String key, String... words) {
        this.key = key;
        this.words = words;
    }

    static Optional<TopList> fromKey(String key) {
        return Arrays.stream(values()).filter(l -> l.key.equals(key)).findFirst();
    }

    String name(boolean ru) {
        return words[ru ? 1 : 0];
    }

    String title(boolean ru) {
        return words[ru ? 3 : 2];
    }

    String description(boolean ru) {
        return words[ru ? 5 : 4];
    }

    String note(boolean ru) {
        return words[ru ? 7 : 6];
    }
}
