package dev.pulse.telegram;

import static dev.pulse.telegram.BotTexts.w;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.pulse.account.AccountService;
import dev.pulse.account.QuietHours;
import lombok.RequiredArgsConstructor;

/**
 * /quiet: hours without signals. A bot is not told the person's time zone, so it asks what time it is
 * for them, with 24 buttons, and works the zone out from the answer.
 */
@RequiredArgsConstructor
final class QuietCommands {

    static final String DEFAULT_HOURS = "23-8";
    private static final Pattern HOURS = Pattern.compile("(\\d{1,2})(?::00)?-(\\d{1,2})(?::00)?");

    private final AccountService accounts;

    record Reply(String text, List<List<TelegramApi.Button>> buttons) {
    }

    /** @param arg "23-8", "off", or null to be asked */
    Reply handle(long userId, String arg, Instant now, boolean ru) {
        QuietHours current = accounts.settings(userId).quiet();
        if ("off".equalsIgnoreCase(arg)) {
            accounts.setQuiet(userId, null);
            return new Reply(w(ru, "Quiet hours are off: signals may come at any time.", "Тихие часы выключены: сигналы могут прийти в любое время."), List.of());
        }
        String hours = arg == null ? current == null ? DEFAULT_HOURS : current.from() + "-" + current.to() : arg;
        QuietHours asked = parse(hours, 0);
        if (asked == null) {
            return new Reply(w(ru, "Two hours from 0 to 23, for example /quiet 23-8. /quiet off turns it off.",
                    "Два часа от 0 до 23, например /quiet 23-8. /quiet off выключит."), List.of());
        }
        if (arg != null && current != null) {
            // the person's clock is known already
            return new Reply(set(userId, new QuietHours(asked.from(), asked.to(), current.offsetMinutes()), ru), List.of());
        }
        String now1 = current == null ? "" : w(ru, "Quiet now: " + span(current) + ". /quiet off turns it off.\n\n", "Сейчас тихо: " + span(current) + ". /quiet off выключит.\n\n");
        return new Reply(now1 + w(ru, "No signals from " + span(asked) + ". What time is it for you now?", "Сигналов не будет с " + span(asked) + ". Сколько у тебя сейчас времени?"),
                clocks(asked.from() + "-" + asked.to(), now));
    }

    /** A pressed clock: "180:23-8", minutes ahead of UTC and the hours. */
    String choose(long userId, String data, boolean ru) {
        String[] parts = data.split(":", 2);
        QuietHours quiet = parse(parts[1], Integer.parseInt(parts[0]));
        if (quiet == null) {
            throw new IllegalArgumentException("not quiet hours: " + data);
        }
        return set(userId, quiet, ru);
    }

    private String set(long userId, QuietHours quiet, boolean ru) {
        accounts.setQuiet(userId, quiet);
        return w(ru, "Quiet from " + span(quiet) + " by your clock: no signals in these hours. Price alerts still come, you set them yourself.\n\n"
                        + "Other hours: /quiet 22-7. Off: /quiet off. After a clock change, press /quiet again.",
                "Тихо с " + span(quiet) + " по твоим часам: сигналы в это время не приходят. Ценовые алерты придут, их ты ставишь сам.\n\n"
                        + "Другие часы: /quiet 22-7. Выключить: /quiet off. Если часы перевели, нажми /quiet ещё раз.");
    }

    static String span(QuietHours quiet) {
        return String.format(Locale.ROOT, "%02d:00-%02d:00", quiet.from(), quiet.to());
    }

    private static QuietHours parse(String hours, int offsetMinutes) {
        Matcher m = HOURS.matcher(hours);
        if (!m.matches()) {
            return null;
        }
        try {
            return new QuietHours(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), offsetMinutes);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Every hour of the day as a clock face, four in a row. The button carries the zone, so a late press is still right. */
    static List<List<TelegramApi.Button>> clocks(String hours, Instant now) {
        long minutes = Math.floorMod(now.getEpochSecond() / 60, 1440L);
        int utcHour = (int) (minutes / 60);
        List<List<TelegramApi.Button>> rows = new ArrayList<>();
        for (int hour = 0; hour < 24; hour++) {
            if (hour % 4 == 0) {
                rows.add(new ArrayList<>());
            }
            // -11..+12 covers every hour of the clock once
            int offset = Math.floorMod(hour - utcHour + 11, 24) - 11;
            rows.getLast().add(new TelegramApi.Button(String.format(Locale.ROOT, "%02d:%02d", hour, minutes % 60), "quiet:" + offset * 60 + ":" + hours));
        }
        return rows;
    }
}
