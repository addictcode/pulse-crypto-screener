package dev.pulse.explain;

import java.util.Locale;

import dev.pulse.signal.Signal;
import dev.pulse.signal.SignalTextRu;
import dev.pulse.signal.Text;

/** The explanation without a model: what this kind of event is and how often the coin has it. */
final class RuleExplainer {

    private RuleExplainer() {
    }

    static Explanation explain(EventFacts f) {
        Signal s = f.signal();
        return new Explanation(
                s.title() + ". " + meaning(s, false) + often(f, false) + after(s, false),
                SignalTextRu.title(s) + ". " + meaning(s, true) + often(f, true) + after(s, true),
                false);
    }

    private static String meaning(Signal s, boolean ru) {
        boolean down = s.direction() < 0;
        return switch (s.type()) {
            case PUMP, DUMP -> ru ? "Для пяти минут это резкое движение: обычно за такое время цена меняется намного меньше."
                    : "That is a sharp move for five minutes: usually the price changes far less in that time.";
            case VOLUME -> ru ? "Монетой вдруг стали торговать намного активнее, чем весь последний час."
                    : "The coin suddenly trades far more than it did over the last hour.";
            case OPEN_INTEREST -> down
                    ? ru ? "Открытый интерес это сумма всех открытых позиций. Он упал: трейдеры быстро закрывают сделки."
                            : "Open interest is the sum of all open positions. It fell: traders are closing trades quickly."
                    : ru ? "Открытый интерес это сумма всех открытых позиций. Он вырос: в монету быстро заходят новые деньги."
                            : "Open interest is the sum of all open positions. It rose: new money is entering the coin quickly.";
            case FUNDING -> down
                    ? ru ? "Фандинг это плата между трейдерами. Сейчас платят те, кто ставит на падение: их заметно больше."
                            : "Funding is a fee between traders. Right now those betting on a fall pay it: there are clearly more of them."
                    : ru ? "Фандинг это плата между трейдерами. Сейчас платят те, кто ставит на рост: их заметно больше."
                            : "Funding is a fee between traders. Right now those betting on a rise pay it: there are clearly more of them.";
            case LIQUIDATIONS -> down
                    ? ru ? "Биржа принудительно закрыла сделки тех, кто ставил на рост с плечом. Такие закрытия это продажи."
                            : "The exchange closed by force the trades of those who bet on a rise with leverage. Such closings are sales."
                    : ru ? "Биржа принудительно закрыла сделки тех, кто ставил на падение с плечом. Такие закрытия это покупки."
                            : "The exchange closed by force the trades of those who bet on a fall with leverage. Such closings are purchases.";
            case WALL -> down
                    ? ru ? "Чуть выше цены стоит крупная заявка на продажу. Её могут исполнить или убрать в любой момент."
                            : "A large sell order stands just above the price. It can be filled or taken away at any moment."
                    : ru ? "Чуть ниже цены стоит крупная заявка на покупку. Её могут исполнить или убрать в любой момент."
                            : "A large buy order stands just below the price. It can be filled or taken away at any moment.";
        };
    }

    private static String often(EventFacts f, boolean ru) {
        if (!f.weekWatched()) {
            return "";
        }
        int same = f.sameKindWeek();
        if (same == 0) {
            return ru ? " За неделю до этого у монеты такого не было." : " The coin had nothing like it in the week before.";
        }
        return ru ? " За неделю до этого такое у монеты уже было, раз: " + same + "."
                : " The coin had this " + same + (same == 1 ? " time" : " times") + " in the week before.";
    }

    private static String after(Signal s, boolean ru) {
        if (s.ret1h() == null) {
            return "";
        }
        String change = Text.pct(s.ret1h(), 2);
        return ru ? String.format(Locale.ROOT, " Через час после события цена изменилась на %s.", change.replace('.', ','))
                : String.format(Locale.ROOT, " An hour after it the price had changed by %s.", change);
    }
}
